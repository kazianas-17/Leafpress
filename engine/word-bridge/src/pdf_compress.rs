use flate2::read::ZlibDecoder;
use image::codecs::jpeg::JpegEncoder;
use image::imageops::FilterType;
use image::{DynamicImage, GrayImage, ImageFormat, RgbImage};
use lopdf::{Dictionary, Document, Object, ObjectId};
use std::collections::{HashSet, VecDeque};
use std::io::{Cursor, Read};

const MAX_DECOMPRESS_BYTES: u64 = 64 * 1024 * 1024;
const MIN_IMAGE_BYTES_TO_TOUCH: usize = 8 * 1024;
const MIN_IMAGE_PIXELS_TO_TOUCH: u64 = 10_000;

/// Compresses a PDF in-place structurally and by downsampling/re-encoding
/// oversized embedded raster images while preserving all vector text, fonts,
/// links, and transparency masks.
pub fn compress_pdf_smart(
    input_path: &str,
    output_path: &str,
    max_image_dim: u32,
    jpeg_quality: u8,
) -> Result<(), String> {
    let orig_bytes =
        std::fs::read(input_path).map_err(|e| format!("Failed to read input PDF: {e}"))?;

    let mut doc = Document::load_mem(&orig_bytes)
        .map_err(|e| format!("Failed to parse PDF for compression: {e}"))?;

    if doc.is_encrypted() {
        return Err("Cannot compress an encrypted PDF. Unlock it first.".to_string());
    }

    // 1. Collect object IDs referenced as /SMask or /Mask so we never corrupt alpha masks.
    let protected_masks = collect_mask_object_ids(&doc);

    // 2. Strip heavy optional metadata/thumbnail bloat (/Thumb, /PieceInfo).
    strip_redundant_metadata(&mut doc);

    // 3. Recompress oversized /XObject /Image streams (strictly-smaller guard per image).
    let all_ids: Vec<ObjectId> = doc.objects.keys().copied().collect();
    for id in all_ids {
        if protected_masks.contains(&id) {
            continue;
        }
        try_recompress_image_object(&mut doc, id, max_image_dim, jpeg_quality);
    }

    // 4. Purge unreferenced objects (dropped thumbnails, old incremental revisions).
    gc_unreachable_objects(&mut doc);

    // 5. Mark already-filtered and font streams so lopdf::compress() never double-compresses them.
    let ids_after_gc: Vec<ObjectId> = doc.objects.keys().copied().collect();
    for id in ids_after_gc {
        if let Some(Object::Stream(stream)) = doc.objects.get_mut(&id) {
            let has_filter = stream.dict.has(b"Filter");
            let is_font_stream = stream.dict.has(b"Length1")
                || stream.dict.has(b"Length2")
                || stream.dict.has(b"Length3")
                || stream
                    .dict
                    .get(b"Subtype")
                    .ok()
                    .and_then(|o| o.as_name().ok())
                    .is_some_and(|n| {
                        n == b"Type1C" || n == b"CIDFontType0C" || n == b"OpenType"
                    });
            if has_filter || is_font_stream {
                stream.allows_compression = false;
            }
        }
    }

    doc.compress();
    doc.renumber_objects();

    // 6. Save classic first (non-mutating layout), then modern PDF 1.5 object streams,
    //    and keep whichever valid output is strictly smallest.
    let mut best_bytes: Vec<u8> = orig_bytes;

    let mut classic_cursor = Cursor::new(Vec::<u8>::new());
    if doc.save_to(&mut classic_cursor).is_ok() {
        let classic = classic_cursor.into_inner();
        if !classic.is_empty() && classic.len() < best_bytes.len() {
            best_bytes = classic;
        }
    }

    let mut modern_cursor = Cursor::new(Vec::<u8>::new());
    if doc.save_modern(&mut modern_cursor).is_ok() {
        let modern = modern_cursor.into_inner();
        if !modern.is_empty() && modern.len() < best_bytes.len() {
            best_bytes = modern;
        }
    }

    std::fs::write(output_path, &best_bytes)
        .map_err(|e| format!("Failed to write compressed PDF: {e}"))?;

    Ok(())
}

fn collect_mask_object_ids(doc: &Document) -> HashSet<ObjectId> {
    let mut masks = HashSet::new();
    for obj in doc.objects.values() {
        let dict = match obj {
            Object::Stream(s) => &s.dict,
            Object::Dictionary(d) => d,
            _ => continue,
        };
        for key in [b"SMask".as_slice(), b"Mask".as_slice()] {
            if let Ok(Object::Reference(mask_id)) = dict.get(key) {
                masks.insert(*mask_id);
            }
        }
    }
    masks
}

fn strip_redundant_metadata(doc: &mut Document) {
    let ids: Vec<ObjectId> = doc.objects.keys().copied().collect();
    for id in ids {
        if let Some(Object::Dictionary(dict)) = doc.objects.get_mut(&id) {
            dict.remove(b"Thumb");
            dict.remove(b"PieceInfo");
        }
    }
}

#[derive(Clone, Copy)]
enum ImageColorKind {
    Rgb,
    Gray,
}

fn resolve_image_color_kind(doc: &Document, dict: &Dictionary) -> Option<ImageColorKind> {
    let cs_obj = dict.get(b"ColorSpace").ok()?;
    let cs_resolved = doc.dereference(cs_obj).map(|(_, o)| o).unwrap_or(cs_obj);

    match cs_resolved {
        Object::Name(name) => match name.as_slice() {
            b"DeviceRGB" => Some(ImageColorKind::Rgb),
            b"DeviceGray" => Some(ImageColorKind::Gray),
            _ => None, // Skip DeviceCMYK / Separation / DeviceN
        },
        Object::Array(arr) => {
            let first = arr.first()?.as_name().ok()?;
            if first == b"ICCBased" {
                let profile_obj = arr.get(1)?;
                let (_, profile) = doc.dereference(profile_obj).ok()?;
                if let Object::Stream(profile_stream) = profile {
                    let n = profile_stream
                        .dict
                        .get(b"N")
                        .ok()
                        .and_then(|o| o.as_i64().ok())?;
                    return match n {
                        3 => Some(ImageColorKind::Rgb),
                        1 => Some(ImageColorKind::Gray),
                        _ => None,
                    };
                }
            }
            None
        }
        _ => None,
    }
}

#[derive(Clone, Copy)]
enum ImageFilterKind {
    None,
    Flate,
    Jpeg,
    Unsupported,
}

fn detect_single_filter(doc: &Document, dict: &Dictionary) -> ImageFilterKind {
    let Ok(filter_obj) = dict.get(b"Filter") else {
        return ImageFilterKind::None;
    };
    let resolved = doc
        .dereference(filter_obj)
        .map(|(_, o)| o)
        .unwrap_or(filter_obj);

    let name: Option<&[u8]> = match resolved {
        Object::Name(n) => Some(n.as_slice()),
        Object::Array(arr) if arr.len() == 1 => arr[0].as_name().ok(),
        Object::Array(arr) if arr.is_empty() => return ImageFilterKind::None,
        _ => return ImageFilterKind::Unsupported,
    };

    match name {
        Some(b"DCTDecode") => ImageFilterKind::Jpeg,
        Some(b"FlateDecode") => ImageFilterKind::Flate,
        _ => ImageFilterKind::Unsupported,
    }
}

fn has_predictor(doc: &Document, dict: &Dictionary) -> bool {
    let Ok(dp) = dict.get(b"DecodeParms") else {
        return false;
    };
    let resolved = doc.dereference(dp).map(|(_, o)| o).unwrap_or(dp);
    match resolved {
        Object::Dictionary(d) => d
            .get(b"Predictor")
            .ok()
            .and_then(|o| o.as_i64().ok())
            .is_some_and(|p| p > 1),
        Object::Array(arr) => arr.iter().any(|item| {
            let item_res = doc.dereference(item).map(|(_, o)| o).unwrap_or(item);
            if let Object::Dictionary(d) = item_res {
                d.get(b"Predictor")
                    .ok()
                    .and_then(|o| o.as_i64().ok())
                    .is_some_and(|p| p > 1)
            } else {
                false
            }
        }),
        _ => false,
    }
}

fn try_recompress_image_object(
    doc: &mut Document,
    id: ObjectId,
    max_dim: u32,
    jpeg_quality: u8,
) {
    // Read immutable metadata & clone raw content if eligible.
    let (filter_kind, color_kind, width, height, original_len, raw_content) = {
        let Some(Object::Stream(stream)) = doc.objects.get(&id) else {
            return;
        };

        let is_image = stream
            .dict
            .get(b"Subtype")
            .ok()
            .and_then(|o| o.as_name().ok())
            .is_some_and(|n| n == b"Image");
        if !is_image {
            return;
        }

        // Skip 1-bit stencil masks and custom tone-inversion /Decode arrays.
        if stream
            .dict
            .get(b"ImageMask")
            .ok()
            .and_then(|o| o.as_bool().ok())
            .unwrap_or(false)
        {
            return;
        }
        if stream.dict.has(b"Decode") {
            return;
        }

        let original_len = stream.content.len();
        if original_len < MIN_IMAGE_BYTES_TO_TOUCH {
            return;
        }

        let w = match stream
            .dict
            .get(b"Width")
            .ok()
            .and_then(|o| o.as_i64().ok())
        {
            Some(v) if v > 0 && v <= 20_000 => v as u32,
            _ => return,
        };
        let h = match stream
            .dict
            .get(b"Height")
            .ok()
            .and_then(|o| o.as_i64().ok())
        {
            Some(v) if v > 0 && v <= 20_000 => v as u32,
            _ => return,
        };
        if (w as u64) * (h as u64) < MIN_IMAGE_PIXELS_TO_TOUCH {
            return;
        }

        let bpc = stream
            .dict
            .get(b"BitsPerComponent")
            .ok()
            .and_then(|o| o.as_i64().ok())
            .unwrap_or(8);
        if bpc != 8 {
            return;
        }

        let Some(color_kind) = resolve_image_color_kind(doc, &stream.dict) else {
            return;
        };

        let filter_kind = detect_single_filter(doc, &stream.dict);
        match filter_kind {
            ImageFilterKind::Unsupported => return,
            ImageFilterKind::Flate if has_predictor(doc, &stream.dict) => return,
            _ => {}
        }

        (
            filter_kind,
            color_kind,
            w,
            h,
            original_len,
            stream.content.clone(),
        )
    };

    // Decode into a DynamicImage.
    let decoded: DynamicImage = match filter_kind {
        ImageFilterKind::Jpeg => {
            let Ok(img) = image::load_from_memory_with_format(&raw_content, ImageFormat::Jpeg)
            else {
                return;
            };
            img
        }
        ImageFilterKind::Flate | ImageFilterKind::None => {
            let pixels = match filter_kind {
                ImageFilterKind::None => raw_content,
                ImageFilterKind::Flate => {
                    let mut decoder = ZlibDecoder::new(raw_content.as_slice());
                    let mut buf = Vec::new();
                    if decoder
                        .by_ref()
                        .take(MAX_DECOMPRESS_BYTES + 1)
                        .read_to_end(&mut buf)
                        .is_err()
                    {
                        return;
                    }
                    if (buf.len() as u64) > MAX_DECOMPRESS_BYTES {
                        return;
                    }
                    buf
                }
                _ => return,
            };

            match color_kind {
                ImageColorKind::Rgb => {
                    let Some(rgb) = RgbImage::from_raw(width, height, pixels) else {
                        return;
                    };
                    DynamicImage::ImageRgb8(rgb)
                }
                ImageColorKind::Gray => {
                    let Some(gray) = GrayImage::from_raw(width, height, pixels) else {
                        return;
                    };
                    DynamicImage::ImageLuma8(gray)
                }
            }
        }
        ImageFilterKind::Unsupported => return,
    };

    // Downsample only when larger than target max dimension.
    let resized = if decoded.width() > max_dim || decoded.height() > max_dim {
        decoded.resize(max_dim, max_dim, FilterType::Triangle)
    } else {
        decoded
    };

    let out_w = resized.width();
    let out_h = resized.height();

    // Preserve grayscale vs RGB when encoding to JPEG.
    let is_gray = matches!(color_kind, ImageColorKind::Gray)
        || matches!(
            resized,
            DynamicImage::ImageLuma8(_) | DynamicImage::ImageLuma16(_)
        );

    let mut jpeg_buf = Vec::with_capacity(original_len / 2);
    let encode_res = {
        let mut encoder = JpegEncoder::new_with_quality(&mut jpeg_buf, jpeg_quality);
        if is_gray {
            let gray = resized.to_luma8();
            encoder.encode_image(&gray)
        } else {
            let rgb = resized.to_rgb8();
            encoder.encode_image(&rgb)
        }
    };

    if encode_res.is_err() || jpeg_buf.is_empty() {
        return;
    }

    // Strictly-smaller guard: only replace when genuinely smaller.
    if jpeg_buf.len() + 64 >= original_len {
        return;
    }

    if let Some(Object::Stream(stream)) = doc.objects.get_mut(&id) {
        let new_len = jpeg_buf.len() as i64;
        stream.content = jpeg_buf;
        stream.dict.set("Width", Object::Integer(out_w as i64));
        stream.dict.set("Height", Object::Integer(out_h as i64));
        stream.dict.set("BitsPerComponent", Object::Integer(8));
        stream.dict.set(
            "ColorSpace",
            Object::Name(if is_gray {
                b"DeviceGray".to_vec()
            } else {
                b"DeviceRGB".to_vec()
            }),
        );
        stream
            .dict
            .set("Filter", Object::Name(b"DCTDecode".to_vec()));
        stream.dict.set("Length", Object::Integer(new_len));
        stream.dict.remove(b"DecodeParms");
        stream.allows_compression = false;
    }
}

fn gc_unreachable_objects(doc: &mut Document) {
    let mut visited: HashSet<ObjectId> = HashSet::new();
    let mut queue: VecDeque<ObjectId> = VecDeque::new();

    for (_, val) in doc.trailer.iter() {
        collect_refs(val, &mut queue);
    }

    while let Some(id) = queue.pop_front() {
        if !visited.insert(id) {
            continue;
        }
        if let Some(obj) = doc.objects.get(&id) {
            collect_refs(obj, &mut queue);
        }
    }

    doc.objects.retain(|id, _| visited.contains(id));
}

fn collect_refs(obj: &Object, queue: &mut VecDeque<ObjectId>) {
    match obj {
        Object::Reference(id) => queue.push_back(*id),
        Object::Array(arr) => {
            for item in arr {
                collect_refs(item, queue);
            }
        }
        Object::Dictionary(dict) => {
            for (_, val) in dict.iter() {
                collect_refs(val, queue);
            }
        }
        Object::Stream(stream) => {
            for (_, val) in stream.dict.iter() {
                collect_refs(val, queue);
            }
        }
        _ => {}
    }
}
