mod pdf_compress;

use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use lopdf::{Dictionary, Document, Object, ObjectId};
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap};
use std::panic::AssertUnwindSafe;
use std::sync::Once;

static INIT_FONTS: Once = Once::new();

fn read_jstring(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    env.get_string(s)
        .map(Into::into)
        .map_err(|e| format!("invalid JNI string: {e}"))
}

fn to_jstring(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .expect("failed to allocate JNI return string")
        .into_raw()
}

// ============================================================================
// 1. WORDCRAFT ENGINE (Bypassing Session so editing commands are stripped)
// ============================================================================

fn convert_document(input_path: &str, output_path: &str, font_dir: &str) -> Result<(), String> {
    batch_b_engines::convert_word_to_pdf(input_path, output_path, font_dir, "auto")
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_WordNativeBridge_nativeConvertToPdf(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    font_dir: JString,
) -> jstring {
    let result: Result<(), String> = (|| {
        let input = read_jstring(&mut env, &input_path)?;
        let output = read_jstring(&mut env, &output_path)?;
        let fonts = read_jstring(&mut env, &font_dir)?;

        std::panic::catch_unwind(AssertUnwindSafe(|| {
            convert_document(&input, &output, &fonts)
        }))
        .map_err(|_| "native panic inside WordCraft engine".to_string())?
    })();

    let message = result.err().unwrap_or_default();
    to_jstring(&mut env, &message)
}

// ============================================================================
// 2. PDF ENGINE HELPERS (lopdf)
// ============================================================================

fn resolve_obj<'a>(doc: &'a Document, mut obj: &'a Object) -> Option<&'a Object> {
    for _ in 0..8 {
        match obj {
            Object::Reference(id) => obj = doc.get_object(*id).ok()?,
            other => return Some(other),
        }
    }
    None
}

fn resolve_dict<'a>(doc: &'a Document, obj: &'a Object) -> Option<&'a Dictionary> {
    match resolve_obj(doc, obj)? {
        Object::Dictionary(d) => Some(d),
        _ => None,
    }
}

fn obj_to_f32(obj: &Object) -> Option<f32> {
    match obj {
        Object::Real(f) => Some(*f as f32),
        Object::Integer(i) => Some(*i as f32),
        _ => None,
    }
}

fn obj_to_i64(obj: &Object) -> Option<i64> {
    match obj {
        Object::Integer(i) => Some(*i),
        Object::Real(f) => Some(*f as i64),
        _ => None,
    }
}

fn parse_rect(doc: &Document, obj: &Object) -> Option<[f32; 4]> {
    let arr = match resolve_obj(doc, obj)? {
        Object::Array(a) if a.len() >= 4 => a,
        _ => return None,
    };
    let x1 = obj_to_f32(resolve_obj(doc, &arr[0])?)?;
    let y1 = obj_to_f32(resolve_obj(doc, &arr[1])?)?;
    let x2 = obj_to_f32(resolve_obj(doc, &arr[2])?)?;
    let y2 = obj_to_f32(resolve_obj(doc, &arr[3])?)?;
    Some([x1.min(x2), y1.min(y2), x1.max(x2), y1.max(y2)])
}

fn find_inherited<'a>(doc: &'a Document, page_id: ObjectId, key: &[u8]) -> Option<&'a Object> {
    let mut current = page_id;
    for _ in 0..16 {
        let dict = match doc.get_object(current).ok()? {
            Object::Dictionary(d) => d,
            _ => return None,
        };
        if let Ok(val) = dict.get(key) {
            return Some(val);
        }
        match dict.get(b"Parent").ok()? {
            Object::Reference(parent_id) => current = *parent_id,
            _ => return None,
        }
    }
    None
}

/// Flattens inherited MediaBox, CropBox, Resources, and Rotate onto a page dictionary
/// so reparenting into a flat /Pages tree never loses layout or fonts.
fn flatten_page_inheritance(doc: &mut Document, page_id: ObjectId) {
    let inherited_keys: [&[u8]; 4] = [b"MediaBox", b"CropBox", b"Resources", b"Rotate"];
    let mut missing: Vec<(&[u8], Object)> = Vec::new();

    if let Ok(Object::Dictionary(page_dict)) = doc.get_object(page_id) {
        for key in inherited_keys {
            if !page_dict.has(key) {
                if let Some(val) = find_inherited(doc, page_id, key) {
                    missing.push((key, val.clone()));
                }
            }
        }
    }

    if !missing.is_empty() {
        if let Ok(Object::Dictionary(page_dict)) = doc.get_object_mut(page_id) {
            for (key, val) in missing {
                page_dict.set(key.to_vec(), val);
            }
        }
    }
}

fn collect_name_tree_dests(doc: &Document, node_obj: &Object, out: &mut HashMap<Vec<u8>, Object>, depth: u8) {
    if depth > 16 {
        return;
    }
    let Some(dict) = resolve_dict(doc, node_obj) else {
        return;
    };
    if let Ok(names_obj) = dict.get(b"Names") {
        if let Some(Object::Array(arr)) = resolve_obj(doc, names_obj) {
            let mut i = 0;
            while i + 1 < arr.len() {
                if let Some(Object::String(k, _)) = resolve_obj(doc, &arr[i]) {
                    out.insert(k.clone(), arr[i + 1].clone());
                }
                i += 2;
            }
        }
    }
    if let Ok(kids_obj) = dict.get(b"Kids") {
        if let Some(Object::Array(kids)) = resolve_obj(doc, kids_obj) {
            for kid in kids {
                collect_name_tree_dests(doc, kid, out, depth + 1);
            }
        }
    }
}

fn build_named_dests(doc: &Document) -> HashMap<Vec<u8>, Object> {
    let mut map = HashMap::new();
    let Ok(root_ref) = doc.trailer.get(b"Root") else {
        return map;
    };
    let Some(catalog) = resolve_dict(doc, root_ref) else {
        return map;
    };

    if let Ok(dests_obj) = catalog.get(b"Dests") {
        if let Some(dests_dict) = resolve_dict(doc, dests_obj) {
            for (k, v) in dests_dict.iter() {
                map.insert(k.clone(), v.clone());
            }
        }
    }
    if let Ok(names_obj) = catalog.get(b"Names") {
        if let Some(names_dict) = resolve_dict(doc, names_obj) {
            if let Ok(dests_tree) = names_dict.get(b"Dests") {
                collect_name_tree_dests(doc, dests_tree, &mut map, 0);
            }
        }
    }
    map
}

fn resolve_dest_page(
    doc: &Document,
    dest_obj: &Object,
    page_id_to_index: &HashMap<ObjectId, usize>,
    named_dests: &HashMap<Vec<u8>, Object>,
) -> Option<usize> {
    match resolve_obj(doc, dest_obj)? {
        Object::Array(arr) => {
            if let Some(Object::Reference(page_id)) = arr.first() {
                page_id_to_index.get(page_id).copied()
            } else {
                None
            }
        }
        Object::Dictionary(d) => {
            let inner = d.get(b"D").ok()?;
            resolve_dest_page(doc, inner, page_id_to_index, named_dests)
        }
        Object::String(key, _) | Object::Name(key) => {
            let target = named_dests.get(key)?;
            resolve_dest_page(doc, target, page_id_to_index, named_dests)
        }
        _ => None,
    }
}

fn normalize_rect_with_rotation(rect: [f32; 4], page_box: [f32; 4], rotation: i64) -> [f32; 4] {
    let w = (page_box[2] - page_box[0]).max(1.0);
    let h = (page_box[3] - page_box[1]).max(1.0);

    // Normalized top-left coordinates in unrotated PDF space
    let x1 = ((rect[0] - page_box[0]) / w).clamp(0.0, 1.0);
    let x2 = ((rect[2] - page_box[0]) / w).clamp(0.0, 1.0);
    let y1 = (1.0 - (rect[3] - page_box[1]) / h).clamp(0.0, 1.0);
    let y2 = (1.0 - (rect[1] - page_box[1]) / h).clamp(0.0, 1.0);

    match rotation.rem_euclid(360) {
        90 => [1.0 - y2, x1, 1.0 - y1, x2],
        180 => [1.0 - x2, 1.0 - y2, 1.0 - x1, 1.0 - y1],
        270 => [y1, 1.0 - x2, y2, 1.0 - x1],
        _ => [x1, y1, x2, y2],
    }
}

// ============================================================================
// 3. PDF CLICKABLE LINK EXTRACTION
// ============================================================================

fn extract_pdf_page_links(pdf_path: &str, page_index: i32) -> Result<Value, String> {
    if page_index < 0 {
        return Err("pageIndex must be >= 0".into());
    }
    let doc = Document::load(pdf_path).map_err(|e| format!("failed to load PDF: {e}"))?;
    let pages = doc.get_pages();
    let target_page_num = (page_index as u32) + 1;
    let Some(&page_id) = pages.get(&target_page_num) else {
        return Ok(json!({ "ok": true, "links": [] }));
    };

    let page_id_to_index: HashMap<ObjectId, usize> = pages
        .iter()
        .map(|(&num, &id)| (id, (num.saturating_sub(1)) as usize))
        .collect();

    let page_box = find_inherited(&doc, page_id, b"CropBox")
        .and_then(|o| parse_rect(&doc, o))
        .or_else(|| find_inherited(&doc, page_id, b"MediaBox").and_then(|o| parse_rect(&doc, o)))
        .unwrap_or([0.0, 0.0, 612.0, 792.0]);

    let rotation = find_inherited(&doc, page_id, b"Rotate")
        .and_then(|o| resolve_obj(&doc, o))
        .and_then(obj_to_i64)
        .unwrap_or(0);

    let page_dict = match doc.get_object(page_id) {
        Ok(Object::Dictionary(d)) => d,
        _ => return Ok(json!({ "ok": true, "links": [] })),
    };

    let Ok(annots_obj) = page_dict.get(b"Annots") else {
        return Ok(json!({ "ok": true, "links": [] }));
    };
    let Some(Object::Array(annots)) = resolve_obj(&doc, annots_obj) else {
        return Ok(json!({ "ok": true, "links": [] }));
    };

    let named_dests = build_named_dests(&doc);
    let mut links: Vec<Value> = Vec::new();

    for annot_ref in annots {
        let Some(annot) = resolve_dict(&doc, annot_ref) else {
            continue;
        };
        let is_link = annot
            .get(b"Subtype")
            .ok()
            .and_then(|o| resolve_obj(&doc, o))
            .is_some_and(|o| matches!(o, Object::Name(n) if n == b"Link"));
        if !is_link {
            continue;
        }

        let Some(raw_rect) = annot.get(b"Rect").ok().and_then(|o| parse_rect(&doc, o)) else {
            continue;
        };
        let norm = normalize_rect_with_rotation(raw_rect, page_box, rotation);

        // 1) Action dictionary (/A)
        if let Ok(action_obj) = annot.get(b"A") {
            if let Some(action) = resolve_dict(&doc, action_obj) {
                let action_type = action
                    .get(b"S")
                    .ok()
                    .and_then(|o| resolve_obj(&doc, o))
                    .and_then(|o| match o {
                        Object::Name(n) => Some(n.as_slice()),
                        _ => None,
                    });

                if action_type == Some(b"URI") {
                    if let Ok(uri_obj) = action.get(b"URI") {
                        if let Some(Object::String(bytes, _)) = resolve_obj(&doc, uri_obj) {
                            let url = String::from_utf8_lossy(bytes).trim().to_string();
                            if !url.is_empty() {
                                links.push(json!({
                                    "x1": norm[0], "y1": norm[1],
                                    "x2": norm[2], "y2": norm[3],
                                    "type": "uri",
                                    "url": url,
                                }));
                                continue;
                            }
                        }
                    }
                } else if action_type == Some(b"GoTo") {
                    if let Ok(dest_obj) = action.get(b"D") {
                        if let Some(target_page) =
                            resolve_dest_page(&doc, dest_obj, &page_id_to_index, &named_dests)
                        {
                            links.push(json!({
                                "x1": norm[0], "y1": norm[1],
                                "x2": norm[2], "y2": norm[3],
                                "type": "goto",
                                "page": target_page,
                            }));
                            continue;
                        }
                    }
                }
            }
        }

        // 2) Direct destination (/Dest)
        if let Ok(dest_obj) = annot.get(b"Dest") {
            if let Some(target_page) =
                resolve_dest_page(&doc, dest_obj, &page_id_to_index, &named_dests)
            {
                links.push(json!({
                    "x1": norm[0], "y1": norm[1],
                    "x2": norm[2], "y2": norm[3],
                    "type": "goto",
                    "page": target_page,
                }));
            }
        }
    }

    Ok(json!({ "ok": true, "links": links }))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeGetPdfPageLinks(
    mut env: JNIEnv,
    _class: JClass,
    pdf_path: JString,
    page_index: jint,
) -> jstring {
    let result: Result<Value, String> = (|| {
        let path = read_jstring(&mut env, &pdf_path)?;
        std::panic::catch_unwind(AssertUnwindSafe(|| {
            extract_pdf_page_links(&path, page_index)
        }))
        .map_err(|_| "native panic extracting PDF links".to_string())?
    })();

    let payload = match result {
        Ok(val) => val.to_string(),
        Err(err) => json!({ "ok": false, "error": err, "links": [] }).to_string(),
    };
    to_jstring(&mut env, &payload)
}

// ============================================================================
// 4. PDF TOOLS: MERGE, SPLIT / REORDER / DELETE / ROTATE, COMPRESS
// ============================================================================

fn merge_pdfs(input_paths: &[String], output_path: &str) -> Result<(), String> {
    if input_paths.is_empty() {
        return Err("no input PDFs provided".into());
    }

    let mut max_id: u32 = 1;
    let mut merged = Document::with_version("1.5");
    let mut all_page_ids: Vec<ObjectId> = Vec::new();

    for path in input_paths {
        let mut doc = Document::load(path)
            .map_err(|e| format!("failed to load '{path}': {e}"))?;

        let orig_pages: Vec<ObjectId> = doc.get_pages().into_values().collect();
        for pid in orig_pages {
            flatten_page_inheritance(&mut doc, pid);
        }

        doc.renumber_objects_with(max_id);
        max_id = doc.max_id.saturating_add(1);

        let renumbered_pages: Vec<ObjectId> = doc.get_pages().into_values().collect();
        all_page_ids.extend(renumbered_pages);

        for (obj_id, obj) in doc.objects {
            let is_structural = match &obj {
                Object::Dictionary(d) => matches!(
                    d.get(b"Type").ok(),
                    Some(Object::Name(n)) if n == b"Catalog" || n == b"Pages"
                ),
                _ => false,
            };
            if !is_structural {
                merged.objects.insert(obj_id, obj);
            }
        }
    }

    if all_page_ids.is_empty() {
        return Err("no pages found across input PDFs".into());
    }

    merged.max_id = max_id;
    let pages_id = merged.new_object_id();
    let catalog_id = merged.new_object_id();

    for &page_id in &all_page_ids {
        if let Ok(Object::Dictionary(dict)) = merged.get_object_mut(page_id) {
            dict.set("Parent", Object::Reference(pages_id));
        }
    }

    let kids: Vec<Object> = all_page_ids.iter().copied().map(Object::Reference).collect();
    let mut pages_dict = Dictionary::new();
    pages_dict.set("Type", Object::Name(b"Pages".to_vec()));
    pages_dict.set("Kids", Object::Array(kids));
    pages_dict.set("Count", Object::Integer(all_page_ids.len() as i64));
    merged.objects.insert(pages_id, Object::Dictionary(pages_dict));

    let mut catalog_dict = Dictionary::new();
    catalog_dict.set("Type", Object::Name(b"Catalog".to_vec()));
    catalog_dict.set("Pages", Object::Reference(pages_id));
    merged.objects.insert(catalog_id, Object::Dictionary(catalog_dict));

    merged.trailer.set("Root", Object::Reference(catalog_id));
    merged.prune_objects();
    merged.compress();
    merged.renumber_objects();

    merged
        .save(output_path)
        .map_err(|e| format!("failed to save merged PDF: {e}"))?;

    Ok(())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeMergePdfs(
    mut env: JNIEnv,
    _class: JClass,
    input_paths_json: JString,
    output_path: JString,
) -> jstring {
    let result: Result<(), String> = (|| {
        let json_str = read_jstring(&mut env, &input_paths_json)?;
        let out_path = read_jstring(&mut env, &output_path)?;
        let parsed: Value = serde_json::from_str(&json_str)
            .map_err(|e| format!("invalid inputPathsJson: {e}"))?;
        let paths: Vec<String> = parsed
            .as_array()
            .ok_or_else(|| "inputPathsJson must be a JSON array".to_string())?
            .iter()
            .filter_map(|v| v.as_str().map(ToString::to_string))
            .collect();

        std::panic::catch_unwind(AssertUnwindSafe(|| merge_pdfs(&paths, &out_path)))
            .map_err(|_| "native panic merging PDFs".to_string())?
    })();

    let message = result.err().unwrap_or_default();
    to_jstring(&mut env, &message)
}

/// Handles Split, Extract, Delete, Reorder, and Rotate in a single fast native pass.
/// `operations_json`: [{"page": 1, "rotate": 0}, {"page": 3, "rotate": 90}, ...] (1-based pages)
fn transform_pdf_pages(input_path: &str, output_path: &str, operations_json: &str) -> Result<(), String> {
    let ops_val: Value = serde_json::from_str(operations_json)
        .map_err(|e| format!("invalid operationsJson: {e}"))?;
    let ops = ops_val
        .as_array()
        .ok_or_else(|| "operationsJson must be a JSON array".to_string())?;
    if ops.is_empty() {
        return Err("at least one output page is required".into());
    }

    let mut doc = Document::load(input_path)
        .map_err(|e| format!("failed to load PDF: {e}"))?;
    let pages_map: BTreeMap<u32, ObjectId> = doc.get_pages();

    let mut used_ids: HashMap<ObjectId, bool> = HashMap::new();
    let mut new_page_ids: Vec<ObjectId> = Vec::with_capacity(ops.len());

    for op in ops {
        let page_num = op
            .get("page")
            .and_then(Value::as_u64)
            .ok_or_else(|| "each operation requires a 1-based integer 'page'".to_string())?
            as u32;
        let delta_rot = op.get("rotate").and_then(Value::as_i64).unwrap_or(0);

        let &orig_id = pages_map
            .get(&page_num)
            .ok_or_else(|| format!("page {page_num} out of bounds"))?;

        flatten_page_inheritance(&mut doc, orig_id);

        let target_id = if used_ids.contains_key(&orig_id) {
            let cloned = doc
                .get_object(orig_id)
                .map_err(|e| format!("failed to clone page {page_num}: {e}"))?
                .clone();
            doc.add_object(cloned)
        } else {
            used_ids.insert(orig_id, true);
            orig_id
        };

        if delta_rot != 0 {
            if let Ok(Object::Dictionary(dict)) = doc.get_object_mut(target_id) {
                let current_rot = dict
                    .get(b"Rotate")
                    .ok()
                    .and_then(obj_to_i64)
                    .unwrap_or(0);
                let final_rot = (current_rot + delta_rot).rem_euclid(360);
                dict.set("Rotate", Object::Integer(final_rot));
            }
        }

        new_page_ids.push(target_id);
    }

    let new_pages_id = doc.new_object_id();
    for &pid in &new_page_ids {
        if let Ok(Object::Dictionary(dict)) = doc.get_object_mut(pid) {
            dict.set("Parent", Object::Reference(new_pages_id));
        }
    }

    let kids: Vec<Object> = new_page_ids.iter().copied().map(Object::Reference).collect();
    let mut pages_dict = Dictionary::new();
    pages_dict.set("Type", Object::Name(b"Pages".to_vec()));
    pages_dict.set("Kids", Object::Array(kids));
    pages_dict.set("Count", Object::Integer(new_page_ids.len() as i64));
    doc.objects.insert(new_pages_id, Object::Dictionary(pages_dict));

    let catalog_id = match doc.trailer.get(b"Root").ok() {
        Some(Object::Reference(id)) => *id,
        _ => return Err("PDF trailer missing /Root catalog".into()),
    };
    if let Ok(Object::Dictionary(catalog)) = doc.get_object_mut(catalog_id) {
        catalog.set("Pages", Object::Reference(new_pages_id));
    }

    doc.prune_objects();
    doc.compress();
    doc.renumber_objects();

    doc.save(output_path)
        .map_err(|e| format!("failed to save transformed PDF: {e}"))?;

    Ok(())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeTransformPdfPages(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    operations_json: JString,
) -> jstring {
    let result: Result<(), String> = (|| {
        let input = read_jstring(&mut env, &input_path)?;
        let output = read_jstring(&mut env, &output_path)?;
        let ops = read_jstring(&mut env, &operations_json)?;

        std::panic::catch_unwind(AssertUnwindSafe(|| {
            transform_pdf_pages(&input, &output, &ops)
        }))
        .map_err(|_| "native panic transforming PDF pages".to_string())?
    })();

    let message = result.err().unwrap_or_default();
    to_jstring(&mut env, &message)
}

fn compress_pdf(input_path: &str, output_path: &str) -> Result<(), String> {
    let mut doc = Document::load(input_path)
        .map_err(|e| format!("failed to load PDF: {e}"))?;
    doc.prune_objects();
    doc.compress();
    doc.renumber_objects();
    doc.save(output_path)
        .map_err(|e| format!("failed to save compressed PDF: {e}"))?;
    Ok(())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeCompressPdf(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
) -> jstring {
    let result: Result<(), String> = (|| {
        let input = read_jstring(&mut env, &input_path)?;
        let output = read_jstring(&mut env, &output_path)?;
        std::panic::catch_unwind(AssertUnwindSafe(|| {
            pdf_compress::compress_pdf_smart(&input, &output, 1400, 62)
        }))
        .map_err(|_| "Native PDF compression panicked".to_string())??;
        Ok(())
    })();

    let message = result.err().unwrap_or_default();
    to_jstring(&mut env, &message)
}

// ============================================================================
// 5. PDF TOOLKIT (Passwords, N-Up, Watermark, Page Numbers via lopdf)
// ============================================================================

mod pdf_toolkit_phase1 {
    use jni::JNIEnv;
    use jni::objects::JString;
    use jni::sys::jstring;
    use lopdf::content::Content;
    use lopdf::encryption::{EncryptionState, EncryptionVersion, Permissions};
    use lopdf::{Dictionary, Document, Object, ObjectId, Stream, StringFormat, dictionary};
    use serde_json::{Value, json};
    use std::collections::{BTreeMap, HashMap};
    use std::time::{SystemTime, UNIX_EPOCH};

    pub fn read_jstr(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
        env.get_string(s)
            .map(Into::into)
            .map_err(|e| format!("invalid JNI string: {e}"))
    }

    pub fn to_jstr(env: &mut JNIEnv, s: &str) -> jstring {
        env.new_string(s)
            .expect("failed to allocate JNI return string")
            .into_raw()
    }

    fn is_password_error(msg: &str) -> bool {
        let lower = msg.to_ascii_lowercase();
        lower.contains("decrypt")
            || lower.contains("password")
            || lower.contains("encrypt")
            || lower.contains("auth")
    }

    fn load_doc(input_path: &str, password: &str) -> Result<Document, (bool, String)> {
        if password.is_empty() {
            match Document::load(input_path) {
                Ok(doc) => {
                    if doc.is_encrypted() {
                        Err((true, "This PDF requires a password.".into()))
                    } else {
                        Ok(doc)
                    }
                }
                Err(e) => {
                    let msg = format!("{e}");
                    if is_password_error(&msg) {
                        Err((true, "This PDF requires a password.".into()))
                    } else {
                        Err((false, format!("Failed to open PDF: {msg}")))
                    }
                }
            }
        } else {
            match Document::load_with_password(input_path, password) {
                Ok(mut doc) => {
                    if doc.is_encrypted() {
                        if let Err(e) = doc.decrypt(password) {
                            return Err((true, format!("Incorrect password ({e}).")));
                        }
                    }
                    Ok(doc)
                }
                Err(e) => {
                    let msg = format!("{e}");
                    if is_password_error(&msg) {
                        Err((true, "Incorrect password.".into()))
                    } else {
                        Err((false, format!("Failed to open PDF: {msg}")))
                    }
                }
            }
        }
    }

    fn save_doc(doc: &mut Document, output_path: &str) -> Result<(), String> {
        if let Some(parent) = std::path::Path::new(output_path).parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        doc.save(output_path)
            .map(|_| ())
            .map_err(|e| format!("Failed to save PDF: {e}"))
    }

    fn strip_encrypt_trailer(doc: &mut Document) {
        if let Some(Object::Reference(enc_id)) = doc.trailer.remove(b"Encrypt") {
            doc.objects.remove(&enc_id);
        }
    }

    fn obj_as_f32(obj: &Object) -> Option<f32> {
        match obj {
            Object::Real(v) => Some(*v as f32),
            Object::Integer(v) => Some(*v as f32),
            _ => None,
        }
    }

    fn obj_as_bytes(obj: &Object) -> Option<&[u8]> {
        match obj {
            Object::String(b, _) => Some(b.as_slice()),
            Object::Name(b) => Some(b.as_slice()),
            _ => None,
        }
    }

    fn parse_hex_color(hex: &str, default: (f32, f32, f32)) -> (f32, f32, f32) {
        let s = hex.trim().trim_start_matches('#');
        let s = if s.len() == 8 { &s[2..] } else { s };
        if s.len() != 6 {
            return default;
        }
        let r = u8::from_str_radix(&s[0..2], 16).ok();
        let g = u8::from_str_radix(&s[2..4], 16).ok();
        let b = u8::from_str_radix(&s[4..6], 16).ok();
        match (r, g, b) {
            (Some(r), Some(g), Some(b)) => (r as f32 / 255.0, g as f32 / 255.0, b as f32 / 255.0),
            _ => default,
        }
    }

    fn pdf_escape(text: &str) -> String {
        let mut out = String::with_capacity(text.len() + 8);
        for ch in text.chars() {
            match ch {
                '\\' => out.push_str("\\\\"),
                '(' => out.push_str("\\("),
                ')' => out.push_str("\\)"),
                '\r' | '\n' => out.push(' '),
                c if (c as u32) >= 32 && (c as u32) <= 126 => out.push(c),
                _ => out.push('?'),
            }
        }
        out
    }

    fn resolve_box_from_obj(doc: &Document, obj: &Object) -> Option<[f32; 4]> {
        let resolved = match obj {
            Object::Reference(id) => doc.objects.get(id)?,
            other => other,
        };
        let arr = resolved.as_array().ok()?;
        if arr.len() < 4 {
            return None;
        }
        let x0 = obj_as_f32(&arr[0])?;
        let y0 = obj_as_f32(&arr[1])?;
        let x1 = obj_as_f32(&arr[2])?;
        let y1 = obj_as_f32(&arr[3])?;
        Some([x0.min(x1), y0.min(y1), x0.max(x1), y0.max(y1)])
    }

    fn resolve_page_box(doc: &Document, page_id: ObjectId) -> [f32; 4] {
        let mut cur = Some(page_id);
        for _ in 0..32 {
            let Some(id) = cur else { break };
            let Ok(dict) = doc.get_dictionary(id) else {
                break;
            };
            if let Ok(obj) = dict.get(b"CropBox") {
                if let Some(b) = resolve_box_from_obj(doc, obj) {
                    return b;
                }
            }
            if let Ok(obj) = dict.get(b"MediaBox") {
                if let Some(b) = resolve_box_from_obj(doc, obj) {
                    return b;
                }
            }
            cur = dict.get(b"Parent").ok().and_then(|p| p.as_reference().ok());
        }
        [0.0, 0.0, 595.28, 841.89]
    }

    fn resolve_page_rotate(doc: &Document, page_id: ObjectId) -> i32 {
        let mut cur = Some(page_id);
        for _ in 0..32 {
            let Some(id) = cur else { break };
            let Ok(dict) = doc.get_dictionary(id) else {
                break;
            };
            if let Ok(obj) = dict.get(b"Rotate") {
                if let Some(v) = obj_as_f32(obj) {
                    let r = (v as i32 % 360 + 360) % 360;
                    return match r {
                        90 | 180 | 270 => r,
                        _ => 0,
                    };
                }
            }
            cur = dict.get(b"Parent").ok().and_then(|p| p.as_reference().ok());
        }
        0
    }

    fn resolve_page_resources(doc: &Document, page_id: ObjectId) -> Dictionary {
        let mut cur = Some(page_id);
        for _ in 0..32 {
            let Some(id) = cur else { break };
            let Ok(dict) = doc.get_dictionary(id) else {
                break;
            };
            if let Ok(res_obj) = dict.get(b"Resources") {
                match res_obj {
                    Object::Dictionary(d) => return d.clone(),
                    Object::Reference(rid) => {
                        if let Ok(d) = doc.get_dictionary(*rid) {
                            return d.clone();
                        }
                    }
                    _ => {}
                }
            }
            cur = dict.get(b"Parent").ok().and_then(|p| p.as_reference().ok());
        }
        Dictionary::new()
    }

    fn get_subdict_cloned(doc: &Document, parent: &Dictionary, key: &[u8]) -> Dictionary {
        match parent.get(key) {
            Ok(Object::Dictionary(d)) => d.clone(),
            Ok(Object::Reference(rid)) => doc.get_dictionary(*rid).cloned().unwrap_or_default(),
            _ => Dictionary::new(),
        }
    }

    fn visual_to_page_cm(b: [f32; 4], rot: i32) -> (f32, f32, String) {
        let (x0, y0, x1, y1) = (b[0], b[1], b[2], b[3]);
        let bw = (x1 - x0).max(1.0);
        let bh = (y1 - y0).max(1.0);
        match rot {
            90 => (bh, bw, format!("0 1 -1 0 {:.3} {:.3} cm\n", x1, y0)),
            180 => (bw, bh, format!("-1 0 0 -1 {:.3} {:.3} cm\n", x1, y1)),
            270 => (bh, bw, format!("0 -1 1 0 {:.3} {:.3} cm\n", x0, y1)),
            _ => (bw, bh, format!("1 0 0 1 {:.3} {:.3} cm\n", x0, y0)),
        }
    }

    fn ensure_trailer_id(doc: &mut Document, seed_path: &str) {
        let has_valid_id = doc
            .trailer
            .get(b"ID")
            .ok()
            .and_then(|obj| match obj {
                Object::Array(arr) => Some(arr),
                Object::Reference(rid) => doc.objects.get(rid).and_then(|o| o.as_array().ok()),
                _ => None,
            })
            .and_then(|arr| arr.first())
            .is_some_and(|first| matches!(first, Object::String(b, _) if !b.is_empty()));

        if has_valid_id {
            if let Ok(Object::Reference(rid)) = doc.trailer.get(b"ID").cloned() {
                if let Some(resolved) = doc.objects.get(&rid).cloned() {
                    doc.trailer.set("ID", resolved);
                }
            }
            return;
        }

        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0x5A17_BEEF);
        let mut h: u64 = 0xcbf29ce484222325 ^ (nanos as u64);
        for b in seed_path.as_bytes() {
            h ^= *b as u64;
            h = h.wrapping_mul(0x100000001b3);
        }
        let mut id = Vec::with_capacity(16);
        id.extend_from_slice(&h.to_le_bytes());
        id.extend_from_slice(&(h.rotate_left(29) ^ (nanos >> 64) as u64).to_le_bytes());
        doc.trailer.set(
            "ID",
            Object::Array(vec![
                Object::String(id.clone(), StringFormat::Hexadecimal),
                Object::String(id, StringFormat::Hexadecimal),
            ]),
        );
    }

    fn append_overlay_stream(
        doc: &mut Document,
        page_id: ObjectId,
        overlay_bytes: Vec<u8>,
        tag: &str,
    ) -> Result<(), String> {
        let mut overlay_dict = dictionary! {
            "LeafpressTag" => Object::String(tag.as_bytes().to_vec(), StringFormat::Literal),
        };
        overlay_dict.set("Length", overlay_bytes.len() as i64);
        let mut overlay_stream = Stream::new(overlay_dict, overlay_bytes);
        let _ = overlay_stream.compress();
        let overlay_id = doc.add_object(overlay_stream);

        let existing_contents = doc
            .get_dictionary(page_id)
            .ok()
            .and_then(|d| d.get(b"Contents").ok().cloned());

        let new_array: Vec<Object> = match existing_contents {
            None => vec![Object::Reference(overlay_id)],
            Some(Object::Reference(cid)) => {
                let q_id = doc.add_object(Stream::new(
                    dictionary! { "LeafpressWrap" => Object::String(b"Start".to_vec(), StringFormat::Literal) },
                    b"q\n".to_vec(),
                ));
                let cap_q_id = doc.add_object(Stream::new(
                    dictionary! { "LeafpressWrap" => Object::String(b"End".to_vec(), StringFormat::Literal) },
                    b"Q\n".to_vec(),
                ));
                vec![
                    Object::Reference(q_id),
                    Object::Reference(cid),
                    Object::Reference(cap_q_id),
                    Object::Reference(overlay_id),
                ]
            }
            Some(Object::Array(mut arr)) => {
                let already_wrapped = arr
                    .first()
                    .and_then(|o| o.as_reference().ok())
                    .and_then(|id| doc.objects.get(&id))
                    .and_then(|o| o.as_stream().ok())
                    .and_then(|s| s.dict.get(b"LeafpressWrap").ok())
                    .and_then(obj_as_bytes)
                    == Some(b"Start");
                if already_wrapped {
                    arr.push(Object::Reference(overlay_id));
                    arr
                } else {
                    let q_id = doc.add_object(Stream::new(
                        dictionary! { "LeafpressWrap" => Object::String(b"Start".to_vec(), StringFormat::Literal) },
                        b"q\n".to_vec(),
                    ));
                    let cap_q_id = doc.add_object(Stream::new(
                        dictionary! { "LeafpressWrap" => Object::String(b"End".to_vec(), StringFormat::Literal) },
                        b"Q\n".to_vec(),
                    ));
                    let mut wrapped = Vec::with_capacity(arr.len() + 3);
                    wrapped.push(Object::Reference(q_id));
                    wrapped.extend(arr);
                    wrapped.push(Object::Reference(cap_q_id));
                    wrapped.push(Object::Reference(overlay_id));
                    wrapped
                }
            }
            Some(_) => vec![Object::Reference(overlay_id)],
        };

        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Contents", Object::Array(new_array));
        }
        Ok(())
    }

    fn embed_rgba_xobject(doc: &mut Document, rgba_path: &str) -> Result<(ObjectId, u32, u32), String> {
        let data = std::fs::read(rgba_path)
            .map_err(|e| format!("Failed to read RGBA image: {e}"))?;
        if data.len() < 8 {
            return Err("Invalid RGBA buffer header.".into());
        }
        let w = u32::from_le_bytes([data[0], data[1], data[2], data[3]]);
        let h = u32::from_le_bytes([data[4], data[5], data[6], data[7]]);
        let pixel_count = (w as usize).saturating_mul(h as usize);
        if w == 0 || h == 0 || data.len() < 8 + pixel_count * 4 {
            return Err("Invalid RGBA dimensions or truncated buffer.".into());
        }
        let mut rgb = Vec::with_capacity(pixel_count * 3);
        let mut alpha = Vec::with_capacity(pixel_count);
        for px in data[8..8 + pixel_count * 4].chunks_exact(4) {
            rgb.push(px[0]);
            rgb.push(px[1]);
            rgb.push(px[2]);
            alpha.push(px[3]);
        }

        let mut smask_stream = Stream::new(
            dictionary! {
                "Type" => "XObject",
                "Subtype" => "Image",
                "Width" => w as i64,
                "Height" => h as i64,
                "ColorSpace" => "DeviceGray",
                "BitsPerComponent" => 8,
            },
            alpha,
        );
        let _ = smask_stream.compress();
        let smask_id = doc.add_object(smask_stream);

        let mut img_stream = Stream::new(
            dictionary! {
                "Type" => "XObject",
                "Subtype" => "Image",
                "Width" => w as i64,
                "Height" => h as i64,
                "ColorSpace" => "DeviceRGB",
                "BitsPerComponent" => 8,
                "SMask" => Object::Reference(smask_id),
            },
            rgb,
        );
        let _ = img_stream.compress();
        let img_id = doc.add_object(img_stream);
        Ok((img_id, w, h))
    }

    fn add_extgstate_to_page(doc: &mut Document, page_id: ObjectId, gs_name: &str, alpha: f32) {
        let gs_id = doc.add_object(dictionary! {
            "Type" => "ExtGState",
            "ca" => alpha,
            "CA" => alpha,
        });
        let mut res = resolve_page_resources(doc, page_id);
        let mut gs_dict = get_subdict_cloned(doc, &res, b"ExtGState");
        gs_dict.set(gs_name, Object::Reference(gs_id));
        res.set("ExtGState", Object::Dictionary(gs_dict));
        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Resources", Object::Dictionary(res));
        }
    }

    fn add_font_to_page(doc: &mut Document, page_id: ObjectId, font_key: &str, base_font: &str) {
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font",
            "Subtype" => "Type1",
            "BaseFont" => base_font,
            "Encoding" => "WinAnsiEncoding",
        });
        let mut res = resolve_page_resources(doc, page_id);
        let mut font_dict = get_subdict_cloned(doc, &res, b"Font");
        font_dict.set(font_key, Object::Reference(font_id));
        res.set("Font", Object::Dictionary(font_dict));
        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Resources", Object::Dictionary(res));
        }
    }

    fn add_xobject_to_page(doc: &mut Document, page_id: ObjectId, xobj_key: &str, xobj_id: ObjectId) {
        let mut res = resolve_page_resources(doc, page_id);
        let mut xobj_dict = get_subdict_cloned(doc, &res, b"XObject");
        xobj_dict.set(xobj_key, Object::Reference(xobj_id));
        res.set("XObject", Object::Dictionary(xobj_dict));
        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Resources", Object::Dictionary(res));
        }
    }

    // ---- 1. CHECK ENCRYPTION ----
    pub fn check_encryption(input_path: &str) -> Result<Value, String> {
        match Document::load(input_path) {
            Ok(doc) => {
                if doc.is_encrypted() {
                    Ok(json!({ "ok": true, "encrypted": true, "requiresPassword": true }))
                } else if doc.was_encrypted() {
                    Ok(json!({ "ok": true, "encrypted": true, "requiresPassword": false }))
                } else {
                    Ok(json!({ "ok": true, "encrypted": false, "requiresPassword": false }))
                }
            }
            Err(e) => {
                let msg = format!("{e}");
                if is_password_error(&msg) {
                    Ok(json!({ "ok": true, "encrypted": true, "requiresPassword": true }))
                } else {
                    Err(format!("Failed to inspect PDF: {msg}"))
                }
            }
        }
    }

    // ---- 2. UNLOCK / REMOVE PASSWORD ----
    pub fn unlock_pdf(input_path: &str, password: &str, output_path: &str) -> Result<Value, Value> {
        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;
        strip_encrypt_trailer(&mut doc);
        let page_count = doc.get_pages().len();
        save_doc(&mut doc, output_path).map_err(|e| {
            json!({ "ok": false, "wrongPassword": false, "error": e })
        })?;
        Ok(json!({ "ok": true, "pageCount": page_count }))
    }

    // ---- 3. SET PASSWORD (128-BIT V2 + SELF-VERIFY) ----
    pub fn set_password(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let current_pw = opts.get("currentPassword").and_then(Value::as_str).unwrap_or("");
        let user_pw = opts.get("userPassword").and_then(Value::as_str).unwrap_or("");
        let owner_pw_raw = opts.get("ownerPassword").and_then(Value::as_str).unwrap_or("");
        let owner_pw = if owner_pw_raw.is_empty() { user_pw } else { owner_pw_raw };

        if user_pw.is_empty() && owner_pw.is_empty() {
            return Err(json!({ "ok": false, "error": "Enter a password to protect this PDF." }));
        }

        let mut doc = load_doc(input_path, current_pw).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;

        let allow_print = opts.get("allowPrint").and_then(Value::as_bool).unwrap_or(true);
        let allow_copy = opts.get("allowCopy").and_then(Value::as_bool).unwrap_or(true);
        let allow_modify = opts.get("allowModify").and_then(Value::as_bool).unwrap_or(false);

        let mut perms = Permissions::COPYABLE_FOR_ACCESSIBILITY;
        if allow_print {
            perms |= Permissions::PRINTABLE | Permissions::PRINTABLE_IN_HIGH_QUALITY;
        }
        if allow_copy {
            perms |= Permissions::COPYABLE;
        }
        if allow_modify {
            perms |= Permissions::MODIFIABLE
                | Permissions::ANNOTABLE
                | Permissions::FILLABLE
                | Permissions::ASSEMBLABLE;
        }

        let page_count = doc.get_pages().len();
        strip_encrypt_trailer(&mut doc);
        if matches!(doc.version.as_str(), "1.0" | "1.1" | "1.2" | "1.3") {
            doc.version = "1.4".to_string();
        }
        ensure_trailer_id(&mut doc, input_path);

        let state = EncryptionState::try_from(EncryptionVersion::V2 {
            document: &doc,
            owner_password: owner_pw,
            user_password: user_pw,
            key_length: 128,
            permissions: perms,
        })
        .map_err(|e| json!({ "ok": false, "error": format!("Failed to initialize PDF encryption: {e:?}") }))?;

        doc.encrypt(&state)
            .map_err(|e| json!({ "ok": false, "error": format!("Failed to encrypt PDF: {e}") }))?;

        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;

        // Self-verify that the saved encrypted PDF unlocks cleanly with the password just set.
        let verify_pw = if !user_pw.is_empty() { user_pw } else { owner_pw };
        Document::load_with_password(output_path, verify_pw).map_err(|e| {
            let _ = std::fs::remove_file(output_path);
            json!({ "ok": false, "error": format!("Encryption verification failed: {e}") })
        })?;

        Ok(json!({ "ok": true, "pageCount": page_count }))
    }

    // ---- 4. MULTI-PAGES PER SHEET (N-UP, 100% VECTOR FORM XOBJECTS) ----
    fn copy_obj_recursive(
        src: &Document,
        dst: &mut Document,
        obj: &Object,
        map: &mut HashMap<ObjectId, ObjectId>,
    ) -> Object {
        match obj {
            Object::Reference(old_id) => {
                if let Some(&new_id) = map.get(old_id) {
                    return Object::Reference(new_id);
                }
                let Some(target) = src.objects.get(old_id).cloned() else {
                    return Object::Null;
                };
                let new_id = dst.new_object_id();
                map.insert(*old_id, new_id);
                let remapped = copy_obj_recursive(src, dst, &target, map);
                dst.objects.insert(new_id, remapped);
                Object::Reference(new_id)
            }
            Object::Array(arr) => Object::Array(
                arr.iter()
                    .map(|item| copy_obj_recursive(src, dst, item, map))
                    .collect(),
            ),
            Object::Dictionary(dict) => {
                let mut new_dict = Dictionary::new();
                for (k, v) in dict.iter() {
                    if k.as_slice() == b"Parent" {
                        continue;
                    }
                    new_dict.set(k.clone(), copy_obj_recursive(src, dst, v, map));
                }
                Object::Dictionary(new_dict)
            }
            Object::Stream(st) => {
                let mut new_dict = Dictionary::new();
                for (k, v) in st.dict.iter() {
                    if k.as_slice() == b"Parent" {
                        continue;
                    }
                    new_dict.set(k.clone(), copy_obj_recursive(src, dst, v, map));
                }
                Object::Stream(Stream::new(new_dict, st.content.clone()))
            }
            primitive => primitive.clone(),
        }
    }

    pub fn n_up_pdf(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let src = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;

        let pages_per_sheet = opts.get("pagesPerSheet").and_then(Value::as_u64).unwrap_or(2) as usize;
        let landscape = opts
            .get("landscape")
            .and_then(Value::as_bool)
            .unwrap_or(pages_per_sheet == 2 || pages_per_sheet == 6);
        let margin = opts.get("marginPt").and_then(Value::as_f64).unwrap_or(24.0).clamp(0.0, 100.0) as f32;
        let gutter = opts.get("gutterPt").and_then(Value::as_f64).unwrap_or(12.0).clamp(0.0, 60.0) as f32;
        let draw_border = opts.get("drawBorder").and_then(Value::as_bool).unwrap_or(true);

        let (cols, rows): (usize, usize) = match (pages_per_sheet, landscape) {
            (2, true) => (2, 1),
            (2, false) => (1, 2),
            (4, _) => (2, 2),
            (6, true) => (3, 2),
            (6, false) => (2, 3),
            (9, _) => (3, 3),
            _ => (2, 1),
        };
        let per_sheet = cols * rows;
        let (sheet_w, sheet_h): (f32, f32) = if landscape { (841.89, 595.28) } else { (595.28, 841.89) };

        let src_pages: BTreeMap<u32, ObjectId> = src.get_pages();
        let src_page_ids: Vec<ObjectId> = src_pages.values().copied().collect();
        if src_page_ids.is_empty() {
            return Err(json!({ "ok": false, "error": "PDF has no pages." }));
        }

        let mut dst = Document::with_version("1.5");
        let pages_id = dst.new_object_id();
        let mut obj_map: HashMap<ObjectId, ObjectId> = HashMap::new();
        let mut out_page_kids: Vec<Object> = Vec::new();

        let cell_w = ((sheet_w - 2.0 * margin - (cols.saturating_sub(1) as f32) * gutter) / cols as f32).max(10.0);
        let cell_h = ((sheet_h - 2.0 * margin - (rows.saturating_sub(1) as f32) * gutter) / rows as f32).max(10.0);

        for chunk in src_page_ids.chunks(per_sheet) {
            let mut xobjects = Dictionary::new();
            let mut stream_ops = String::new();

            for (slot, &src_pid) in chunk.iter().enumerate() {
                let bbox = resolve_page_box(&src, src_pid);
                let rot = resolve_page_rotate(&src, src_pid);
                let raw_content = src.get_page_content(src_pid);
                let src_res = resolve_page_resources(&src, src_pid);
                let copied_res = copy_obj_recursive(&src, &mut dst, &Object::Dictionary(src_res), &mut obj_map);

                let mut form_stream = Stream::new(
                    dictionary! {
                        "Type" => "XObject",
                        "Subtype" => "Form",
                        "FormType" => 1,
                        "BBox" => vec![
                            Object::Real(bbox[0] as f64),
                            Object::Real(bbox[1] as f64),
                            Object::Real(bbox[2] as f64),
                            Object::Real(bbox[3] as f64),
                        ],
                        "Resources" => copied_res,
                    },
                    raw_content,
                );
                let _ = form_stream.compress();
                let xobj_id = dst.add_object(form_stream);
                let xname = format!("P{slot}");
                xobjects.set(xname.as_str(), Object::Reference(xobj_id));

                let col = slot % cols;
                let row = slot / cols;
                let cx = margin + col as f32 * (cell_w + gutter);
                let cy = sheet_h - margin - (row + 1) as f32 * cell_h - row as f32 * gutter;

                let (x0, y0, x1, y1) = (bbox[0], bbox[1], bbox[2], bbox[3]);
                let bw = (x1 - x0).max(1.0);
                let bh = (y1 - y0).max(1.0);
                let (vis_w, vis_h) = if rot == 90 || rot == 270 { (bh, bw) } else { (bw, bh) };
                let s = (cell_w / vis_w).min(cell_h / vis_h);
                let dw = vis_w * s;
                let dh = vis_h * s;
                let ox = cx + (cell_w - dw) * 0.5;
                let oy = cy + (cell_h - dh) * 0.5;

                let (a, b, c, d, e, f) = match rot {
                    90 => (0.0, -s, s, 0.0, ox - y0 * s, oy + x1 * s),
                    180 => (-s, 0.0, 0.0, -s, ox + x1 * s, oy + y1 * s),
                    270 => (0.0, s, -s, 0.0, ox + y1 * s, oy - x0 * s),
                    _ => (s, 0.0, 0.0, s, ox - x0 * s, oy - y0 * s),
                };

                stream_ops.push_str(&format!(
                    "q\n{:.3} {:.3} {:.3} {:.3} re W n\n{:.6} {:.6} {:.6} {:.6} {:.3} {:.3} cm\n/{} Do\nQ\n",
                    ox, oy, dw, dh, a, b, c, d, e, f, xname
                ));

                if draw_border {
                    stream_ops.push_str(&format!(
                        "q\n0.75 0.75 0.75 RG 0.6 w {:.3} {:.3} {:.3} {:.3} re S\nQ\n",
                        ox, oy, dw, dh
                    ));
                }
            }

            let mut page_content = Stream::new(dictionary! {}, stream_ops.into_bytes());
            let _ = page_content.compress();
            let content_id = dst.add_object(page_content);

            let page_id = dst.add_object(dictionary! {
                "Type" => "Page",
                "Parent" => Object::Reference(pages_id),
                "MediaBox" => vec![
                    0.into(),
                    0.into(),
                    Object::Real(sheet_w as f64),
                    Object::Real(sheet_h as f64),
                ],
                "Resources" => dictionary! { "XObject" => Object::Dictionary(xobjects) },
                "Contents" => Object::Reference(content_id),
            });
            out_page_kids.push(Object::Reference(page_id));
        }

        let out_count = out_page_kids.len();
        dst.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages",
                "Kids" => Object::Array(out_page_kids),
                "Count" => out_count as i64,
            }),
        );
        let catalog_id = dst.add_object(dictionary! {
            "Type" => "Catalog",
            "Pages" => Object::Reference(pages_id),
        });
        dst.trailer.set("Root", Object::Reference(catalog_id));

        save_doc(&mut dst, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        Ok(json!({ "ok": true, "inputPages": src_page_ids.len(), "outputPages": out_count }))
    }

    // ---- 5. ADD WATERMARK (VECTOR TEXT OR RGBA IMAGE/BANGLA STAMP) ----
    pub fn add_watermark(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;

        let text = opts.get("text").and_then(Value::as_str).unwrap_or("").trim();
        let rgba_path = opts.get("rgbaPath").and_then(Value::as_str).unwrap_or("").trim();
        if text.is_empty() && rgba_path.is_empty() {
            return Err(json!({ "ok": false, "error": "Enter watermark text or pick an image." }));
        }

        let font_size = opts.get("fontSize").and_then(Value::as_f64).unwrap_or(48.0).clamp(8.0, 200.0) as f32;
        let opacity = opts.get("opacity").and_then(Value::as_f64).unwrap_or(0.22).clamp(0.05, 1.0) as f32;
        let rotation_deg = opts.get("rotationDeg").and_then(Value::as_f64).unwrap_or(45.0) as f32;
        let color_hex = opts.get("colorHex").and_then(Value::as_str).unwrap_or("#666666");
        let (cr, cg, cb) = parse_hex_color(color_hex, (0.4, 0.4, 0.4));
        let tiled = opts.get("tiled").and_then(Value::as_bool).unwrap_or(false);
        let position = opts.get("position").and_then(Value::as_str).unwrap_or("center");
        let image_scale = opts.get("imageScale").and_then(Value::as_f64).unwrap_or(0.45).clamp(0.1, 0.95) as f32;

        let rgba_xobj = if !rgba_path.is_empty() {
            Some(embed_rgba_xobject(&mut doc, rgba_path).map_err(|e| json!({ "ok": false, "error": e }))?)
        } else {
            None
        };

        let rad = rotation_deg.to_radians();
        let (cos_a, sin_a) = (rad.cos(), rad.sin());
        let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();

        for &pid in &page_ids {
            let bbox = resolve_page_box(&doc, pid);
            let rot = resolve_page_rotate(&doc, pid);
            let (vw, vh, base_cm) = visual_to_page_cm(bbox, rot);

            add_extgstate_to_page(&mut doc, pid, "LPWMGS", opacity);
            if let Some((img_id, _, _)) = rgba_xobj {
                add_xobject_to_page(&mut doc, pid, "LPWMIMG", img_id);
            } else {
                add_font_to_page(&mut doc, pid, "LPWMF", "Helvetica-Bold");
            }

            let centers: Vec<(f32, f32)> = if tiled {
                let mut pts = Vec::new();
                for r in 0..3 {
                    for c in 0..2 {
                        pts.push((vw * (0.25 + c as f32 * 0.5), vh * (0.20 + r as f32 * 0.30)));
                    }
                }
                pts
            } else {
                let pt = match position {
                    "top_left" => (vw * 0.25, vh * 0.80),
                    "top_right" => (vw * 0.75, vh * 0.80),
                    "bottom_left" => (vw * 0.25, vh * 0.20),
                    "bottom_right" => (vw * 0.75, vh * 0.20),
                    _ => (vw * 0.50, vh * 0.50),
                };
                vec![pt]
            };

            let mut ops = String::new();
            ops.push_str("/Artifact << /Type /Watermark /Subtype /Watermark >> BDC\n");
            ops.push_str("q\n");
            ops.push_str(&base_cm);
            ops.push_str("/LPWMGS gs\n");

            if let Some((_, iw, ih)) = rgba_xobj {
                let aspect = iw as f32 / (ih.max(1) as f32);
                let mut draw_w = vw * if tiled { (image_scale * 0.65).min(0.42) } else { image_scale };
                let mut draw_h = draw_w / aspect.max(0.05);
                let max_h = vh * if tiled { 0.28 } else { 0.70 };
                if draw_h > max_h {
                    draw_h = max_h;
                    draw_w = draw_h * aspect;
                }
                for (cx, cy) in centers {
                    ops.push_str(&format!(
                        "q\n{:.5} {:.5} {:.5} {:.5} {:.3} {:.3} cm\n{:.3} 0 0 {:.3} {:.3} {:.3} cm\n/LPWMIMG Do\nQ\n",
                        cos_a, sin_a, -sin_a, cos_a, cx, cy, draw_w, draw_h, -draw_w * 0.5, -draw_h * 0.5
                    ));
                }
            } else {
                let escaped = pdf_escape(text);
                let eff_size = if tiled { (font_size * 0.72).max(12.0) } else { font_size };
                let est_w = (text.chars().count() as f32) * eff_size * 0.56;
                for (cx, cy) in centers {
                    ops.push_str(&format!(
                        "q\n{:.3} {:.3} {:.3} rg\n{:.5} {:.5} {:.5} {:.5} {:.3} {:.3} cm\nBT /LPWMF {:.2} Tf {:.3} {:.3} Td ({}) Tj ET\nQ\n",
                        cr, cg, cb, cos_a, sin_a, -sin_a, cos_a, cx, cy, eff_size, -est_w * 0.5, -eff_size * 0.35, escaped
                    ));
                }
            }

            ops.push_str("Q\nEMC\n");
            append_overlay_stream(&mut doc, pid, ops.into_bytes(), "Watermark")
                .map_err(|e| json!({ "ok": false, "error": e }))?;
        }

        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        Ok(json!({ "ok": true, "pageCount": page_ids.len() }))
    }

    // ---- 6. REMOVE WATERMARK / PAGE NUMBERS ----
    fn strip_marked_blocks(
        doc: &mut Document,
        page_id: ObjectId,
        target_tag: &str,
        artifact_type: &[u8],
        strip_watermark_annots: bool,
        aggressive_watermark: bool,
    ) -> usize {
        let mut removed = 0usize;

        // 1) Remove Leafpress-tagged overlay streams directly (lossless, zero re-encoding of original content).
        if let Ok(Object::Array(arr)) = doc
            .get_dictionary(page_id)
            .and_then(|d| d.get(b"Contents"))
            .cloned()
        {
            let mut kept = Vec::with_capacity(arr.len());
            for item in arr {
                let is_target = item
                    .as_reference()
                    .ok()
                    .and_then(|id| doc.objects.get(&id))
                    .and_then(|o| o.as_stream().ok())
                    .and_then(|s| s.dict.get(b"LeafpressTag").ok())
                    .and_then(obj_as_bytes)
                    == Some(target_tag.as_bytes());
                if is_target {
                    removed += 1;
                } else {
                    kept.push(item);
                }
            }
            if removed > 0 {
                if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
                    page_dict.set("Contents", Object::Array(kept));
                }
            }
        }

        // 2) Remove PDF /Subtype /Watermark annotations if requested.
        if strip_watermark_annots {
            if let Ok(annots_obj) = doc
                .get_dictionary(page_id)
                .and_then(|d| d.get(b"Annots"))
                .cloned()
            {
                let annots_arr = match annots_obj {
                    Object::Array(a) => Some(a),
                    Object::Reference(rid) => doc.objects.get(&rid).and_then(|o| o.as_array().ok()).cloned(),
                    _ => None,
                };
                if let Some(arr) = annots_arr {
                    let orig_len = arr.len();
                    let kept: Vec<Object> = arr
                        .into_iter()
                        .filter(|item| {
                            let dict = match item {
                                Object::Reference(id) => doc.get_dictionary(*id).ok(),
                                Object::Dictionary(d) => Some(d),
                                _ => None,
                            };
                            let is_wm = dict
                                .and_then(|d| d.get(b"Subtype").ok())
                                .and_then(obj_as_bytes)
                                == Some(b"Watermark");
                            !is_wm
                        })
                        .collect();
                    if kept.len() < orig_len {
                        removed += orig_len - kept.len();
                        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
                            page_dict.set("Annots", Object::Array(kept));
                        }
                    }
                }
            }
        }

        // 3) Strip standard /Artifact << /Type /Watermark | /Pagination >> BDC ... EMC blocks.
        let bytes = doc.get_page_content(page_id);
        if !bytes.is_empty() {
            if let Ok(content) = Content::decode(&bytes) {
                let mut new_ops = Vec::with_capacity(content.operations.len());
                let mut skip_depth: usize = 0;
                let mut stripped_here = 0usize;

                let mut translucent_gs: Vec<Vec<u8>> = Vec::new();
                if aggressive_watermark {
                    let res = resolve_page_resources(doc, page_id);
                    let gs_dict = get_subdict_cloned(doc, &res, b"ExtGState");
                    for (name, val) in gs_dict.iter() {
                        let d = match val {
                            Object::Reference(id) => doc.get_dictionary(*id).ok(),
                            Object::Dictionary(d) => Some(d),
                            _ => None,
                        };
                        if let Some(gd) = d {
                            let ca = gd.get(b"ca").ok().and_then(obj_as_f32).unwrap_or(1.0);
                            if ca < 0.75 {
                                translucent_gs.push(name.clone());
                            }
                        }
                    }
                }

                let ops = content.operations;
                let mut i = 0usize;
                while i < ops.len() {
                    let op = &ops[i];
                    if skip_depth > 0 {
                        if op.operator == "BMC" || op.operator == "BDC" {
                            skip_depth += 1;
                        } else if op.operator == "EMC" {
                            skip_depth -= 1;
                        }
                        i += 1;
                        continue;
                    }

                    if op.operator == "BDC" || op.operator == "BMC" {
                        let tag_is_match = op
                            .operands
                            .first()
                            .and_then(obj_as_bytes)
                            .is_some_and(|t| t == b"Watermark" || t == artifact_type);
                        let prop_is_match = op.operands.get(1).is_some_and(|prop| match prop {
                            Object::Dictionary(d) => {
                                d.get(b"Type").ok().and_then(obj_as_bytes) == Some(artifact_type)
                                    || d.get(b"Subtype").ok().and_then(obj_as_bytes) == Some(artifact_type)
                            }
                            _ => false,
                        });
                        if tag_is_match || prop_is_match {
                            skip_depth = 1;
                            stripped_here += 1;
                            i += 1;
                            continue;
                        }
                    }

                    if aggressive_watermark && op.operator == "q" {
                        let mut depth = 1usize;
                        let mut end = i + 1;
                        let mut uses_translucent = false;
                        let mut has_rotation = false;
                        while end < ops.len() && depth > 0 {
                            let cur = &ops[end];
                            match cur.operator.as_str() {
                                "q" => depth += 1,
                                "Q" => depth -= 1,
                                "gs" => {
                                    if let Some(n) = cur.operands.first().and_then(obj_as_bytes) {
                                        if translucent_gs.iter().any(|g| g.as_slice() == n) {
                                            uses_translucent = true;
                                        }
                                    }
                                }
                                "cm" | "Tm" if cur.operands.len() >= 4 => {
                                    let b = obj_as_f32(&cur.operands[1]).unwrap_or(0.0).abs();
                                    let c = obj_as_f32(&cur.operands[2]).unwrap_or(0.0).abs();
                                    if b > 0.05 && c > 0.05 {
                                        has_rotation = true;
                                    }
                                }
                                _ => {}
                            }
                            end += 1;
                        }
                        if depth == 0 && uses_translucent && has_rotation {
                            stripped_here += 1;
                            i = end;
                            continue;
                        }
                    }

                    new_ops.push(op.clone());
                    i += 1;
                }

                if stripped_here > 0 {
                    if let Ok(encoded) = (Content { operations: new_ops }).encode() {
                        let _ = doc.change_page_content(page_id, encoded);
                        removed += stripped_here;
                    }
                }
            }
        }

        removed
    }

    pub fn remove_watermark(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let aggressive = opts.get("aggressive").and_then(Value::as_bool).unwrap_or(false);
        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;

        let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
        let mut total_removed = 0usize;
        for pid in page_ids {
            total_removed += strip_marked_blocks(&mut doc, pid, "Watermark", b"Watermark", true, aggressive);
        }
        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        Ok(json!({ "ok": true, "removedCount": total_removed }))
    }

    // ---- 7. ADD & REMOVE PAGE NUMBERS ----
    pub fn add_page_numbers(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;

        let position = opts.get("position").and_then(Value::as_str).unwrap_or("bottom_center");
        let format_kind = opts.get("format").and_then(Value::as_str).unwrap_or("n_of_total");
        let start_num = opts.get("startNumber").and_then(Value::as_i64).unwrap_or(1);
        let skip_first = opts.get("skipFirstPage").and_then(Value::as_bool).unwrap_or(false);
        let font_size = opts.get("fontSize").and_then(Value::as_f64).unwrap_or(11.0).clamp(6.0, 48.0) as f32;
        let margin = opts.get("marginPt").and_then(Value::as_f64).unwrap_or(24.0).clamp(8.0, 100.0) as f32;
        let color_hex = opts.get("colorHex").and_then(Value::as_str).unwrap_or("#333333");
        let (cr, cg, cb) = parse_hex_color(color_hex, (0.2, 0.2, 0.2));

        let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
        let total_pages = page_ids.len() as i64;
        let numbered_total = if skip_first { (total_pages - 1).max(1) } else { total_pages.max(1) };

        for (idx, &pid) in page_ids.iter().enumerate() {
            if skip_first && idx == 0 {
                continue;
            }
            strip_marked_blocks(&mut doc, pid, "PageNumber", b"Pagination", false, false);

            let display_num = start_num + (idx as i64) - if skip_first { 1 } else { 0 };
            let display_total = start_num + numbered_total - 1;
            let label = match format_kind {
                "n" => format!("{display_num}"),
                "page_n" => format!("Page {display_num}"),
                "page_n_of_total" => format!("Page {display_num} of {display_total}"),
                "dash_n" => format!("- {display_num} -"),
                _ => format!("{display_num} / {display_total}"),
            };

            let bbox = resolve_page_box(&doc, pid);
            let rot = resolve_page_rotate(&doc, pid);
            let (vw, vh, base_cm) = visual_to_page_cm(bbox, rot);
            add_font_to_page(&mut doc, pid, "LPPNF", "Helvetica");

            let est_w = (label.chars().count() as f32) * font_size * 0.52;
            let tx = match position {
                "bottom_left" | "top_left" => margin,
                "bottom_right" | "top_right" => (vw - margin - est_w).max(margin),
                _ => ((vw - est_w) * 0.5).max(margin),
            };
            let ty = if position.starts_with("top_") {
                (vh - margin - font_size).max(margin)
            } else {
                margin
            };

            let ops = format!(
                "/Artifact << /Type /Pagination /Subtype /Footer >> BDC\nq\n{}{:.3} {:.3} {:.3} rg\nBT /LPPNF {:.2} Tf {:.3} {:.3} Td ({}) Tj ET\nQ\nEMC\n",
                base_cm, cr, cg, cb, font_size, tx, ty, pdf_escape(&label)
            );
            append_overlay_stream(&mut doc, pid, ops.into_bytes(), "PageNumber")
                .map_err(|e| json!({ "ok": false, "error": e }))?;
        }

        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        Ok(json!({ "ok": true, "pageCount": page_ids.len() }))
    }

    pub fn remove_page_numbers(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;

        let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
        let mut total_removed = 0usize;
        for pid in page_ids {
            total_removed += strip_marked_blocks(&mut doc, pid, "PageNumber", b"Pagination", false, false);
        }
        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        Ok(json!({ "ok": true, "removedCount": total_removed }))
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeCheckPdfEncryption(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
) -> jstring {
    let payload = match pdf_toolkit_phase1::read_jstr(&mut env, &input_path) {
        Ok(path) => match std::panic::catch_unwind(AssertUnwindSafe(|| {
            pdf_toolkit_phase1::check_encryption(&path)
        })) {
            Ok(Ok(v)) => v.to_string(),
            Ok(Err(e)) => json!({ "ok": false, "error": e }).to_string(),
            Err(_) => json!({ "ok": false, "error": "native panic checking PDF encryption" }).to_string(),
        },
        Err(e) => json!({ "ok": false, "error": e }).to_string(),
    };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeUnlockPdf(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    password: JString,
    output_path: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let pw = pdf_toolkit_phase1::read_jstr(&mut env, &password).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::unlock_pdf(&inp, &pw, &out)))
            .map_err(|_| json!({ "ok": false, "error": "native panic unlocking PDF" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeSetPdfPassword(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase1::read_jstr(&mut env, &options_json).map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::set_password(&inp, &out, &opts)))
            .map_err(|_| json!({ "ok": false, "error": "native panic encrypting PDF" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeRemovePdfPassword(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    password: JString,
    output_path: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let pw = pdf_toolkit_phase1::read_jstr(&mut env, &password).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::unlock_pdf(&inp, &pw, &out)))
            .map_err(|_| json!({ "ok": false, "error": "native panic removing PDF password" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeNUpPdf(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase1::read_jstr(&mut env, &options_json).map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::n_up_pdf(&inp, &out, &opts)))
            .map_err(|_| json!({ "ok": false, "error": "native panic creating N-Up PDF" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeAddWatermark(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase1::read_jstr(&mut env, &options_json).map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::add_watermark(&inp, &out, &opts)))
            .map_err(|_| json!({ "ok": false, "error": "native panic adding watermark" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeRemoveWatermark(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase1::read_jstr(&mut env, &options_json).map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::remove_watermark(&inp, &out, &opts)))
            .map_err(|_| json!({ "ok": false, "error": "native panic removing watermark" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeAddPageNumbers(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase1::read_jstr(&mut env, &options_json).map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::add_page_numbers(&inp, &out, &opts)))
            .map_err(|_| json!({ "ok": false, "error": "native panic adding page numbers" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeRemovePageNumbers(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase1::read_jstr(&mut env, &input_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase1::read_jstr(&mut env, &output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase1::read_jstr(&mut env, &options_json).map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| pdf_toolkit_phase1::remove_page_numbers(&inp, &out, &opts)))
            .map_err(|_| json!({ "ok": false, "error": "native panic removing page numbers" }))?
    })();
    let payload = match res { Ok(v) | Err(v) => v.to_string() };
    pdf_toolkit_phase1::to_jstr(&mut env, &payload)
}

// ============================================================================
// 6. BATCH B ENGINES (Bangla Fonts + Bijoy ANSI->Unicode, Rust Markdown, TXT)
// ============================================================================

mod batch_b_engines {
    use jni::JNIEnv;
    use jni::objects::JString;
    use jni::sys::jstring;
    use pulldown_cmark::{CodeBlockKind, Event, HeadingLevel, Options, Parser, Tag, TagEnd};
    use serde_json::{Value, json};
    use std::fs::File;
    use std::io::{BufRead, BufReader, Read, Seek, SeekFrom};
    use std::path::Path;
    use std::sync::{Arc, Once};
    use wordcraft_doc::{Block, Blocks, Document, Paragraph, Run};

    static INIT_BANGLA_FONTS: Once = Once::new();

    pub fn read_jstr(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
        env.get_string(s)
            .map(Into::into)
            .map_err(|e| format!("invalid JNI string: {e}"))
    }

    pub fn to_jstr(env: &mut JNIEnv, s: &str) -> jstring {
        env.new_string(s)
            .expect("failed to allocate JNI return string")
            .into_raw()
    }

    fn load_bangla_fonts_from_dir(dir: &Path, loaded: &mut usize) {
        let Ok(entries) = std::fs::read_dir(dir) else {
            return;
        };
        let db = wordcraft_fonts::FontDb::global();
        for entry in entries.flatten() {
            let path = entry.path();
            let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
                continue;
            };
            let lower = name.to_ascii_lowercase();
            let is_font = lower.ends_with(".ttf") || lower.ends_with(".otf");
            let is_bengali = lower.contains("bengali")
                || lower.contains("bangla")
                || lower.contains("siliguri")
                || lower.contains("kalpurush")
                || lower.contains("nikosh")
                || lower.contains("solaiman")
                || lower.contains("lohit-bengali");
            if is_font && is_bengali {
                if let Ok(bytes) = std::fs::read(&path) {
                    *loaded += db.add_font(bytes);
                }
            }
        }
    }

    fn ensure_fonts_ready(font_dir: &str) {
        INIT_BANGLA_FONTS.call_once(|| {
            if !font_dir.is_empty() {
                // SAFETY: Executed once before WordCraft's global FontDb initializes.
                unsafe {
                    std::env::set_var("CRAFT_FONTS_DIR", font_dir);
                }
            }
            let mut loaded = 0usize;
            if !font_dir.is_empty() {
                load_bangla_fonts_from_dir(Path::new(font_dir), &mut loaded);
            }
            // Also register Android system Bengali fonts if present.
            let db = wordcraft_fonts::FontDb::global();
            for sys_path in [
                "/system/fonts/NotoSansBengali-Regular.ttf",
                "/system/fonts/NotoSansBengali-Bold.ttf",
                "/system/fonts/NotoSansBengaliUI-Regular.ttf",
                "/system/fonts/NotoSansBengaliUI-Bold.ttf",
                "/system/fonts/NotoSerifBengali-Regular.ttf",
                "/system/fonts/NotoSerifBengali-Bold.ttf",
            ] {
                let p = Path::new(sys_path);
                if p.exists() {
                    if let Ok(bytes) = std::fs::read(p) {
                        loaded += db.add_font(bytes);
                    }
                }
            }
            let _ = loaded;
        });
    }

    // ------------------------------------------------------------------------
    // BIJOY ANSI -> UNICODE BANGLA CONVERTER
    // ------------------------------------------------------------------------

    fn is_bijoy_font_name(font: &str) -> bool {
        let lower = font.trim().to_ascii_lowercase();
        if lower.is_empty() {
            return false;
        }
        // Never treat Unicode Bangla fonts as ANSI.
        if lower.contains("unicode")
            || lower.contains("noto")
            || lower.contains("siliguri")
            || lower.contains("kalpurush")
            || lower.contains("solaiman")
            || lower.contains("nikosh")
            || lower.contains("siyam")
            || lower.contains("vrinda")
            || lower.contains("nirmala")
        {
            return false;
        }
        const BIJOY_HINTS: &[&str] = &[
            "sutonny",
            "tonny",
            "sulekha",
            "boishakhi",
            "ruposhi",
            "bijoy",
            "adhonik",
            "proshika",
            "bangsee",
            "chandrabati",
            "elora",
            "khaled",
            "moina",
            "moynamoti",
            "shonar bangla ansi",
            "bn-",
            "bng",
        ];
        BIJOY_HINTS.iter().any(|h| lower.contains(h))
    }

    fn has_unicode_bangla(s: &str) -> bool {
        s.chars().any(|c| ('\u{0980}'..='\u{09FF}').contains(&c))
    }

    fn is_bijoy_special_marker(c: char) -> bool {
        matches!(
            c,
            '†' | '‡' | '©' | '¬' | '¶' | 'µ' | 'ÿ' | 'Ö' | 'Ð' | 'Û' | 'Æ' | 'Ï'
                | '›' | '½' | '¸' | 'ï' | 'Š' | '‰' | 'ª' | '¨' | 'š' | 'œ' | 'ž'
                | 'Ÿ' | '±' | '²' | '³' | '´' | '·' | '¹' | 'º' | '¼' | '¾' | '¿'
                | 'À' | 'Á' | 'Â' | 'Ã' | 'Ä' | 'Å' | 'Ç' | 'È' | 'É' | 'Ê' | 'Ë'
                | 'Ì' | 'Í' | 'Î' | 'Ñ' | 'Ò' | 'Ó' | 'Ô' | 'Õ' | '×' | 'Ø' | 'Ù'
                | 'Ú' | 'Ü' | 'Ý' | 'Þ' | 'ß' | 'à' | 'á' | 'â' | 'ã' | 'ä' | 'å'
                | 'æ' | 'ç' | 'è' | 'é' | 'ê' | 'ë' | 'ì' | 'í' | 'î' | 'ð' | 'ñ'
                | 'ò' | 'ó' | 'ô' | 'õ' | 'ö' | '÷' | 'ø' | 'ù' | 'ú' | 'û' | 'ü'
                | 'ý' | 'þ' | 'ˆ' | '‹' | 'Œ' | 'Ž' | '¡' | '¢' | '£' | '¤' | '¥'
                | '¦' | '§' | '«' | '®' | '¯' | '°'
        )
    }

    fn looks_like_english_path_or_url(s: &str) -> bool {
        let lower = s.to_ascii_lowercase();
        lower.contains(":\\")
            || lower.contains("http://")
            || lower.contains("https://")
            || lower.contains("www.")
            || lower.contains(".doc")
            || lower.contains(".pdf")
            || lower.contains("@")
    }

    /// High-confidence detector for Bijoy ANSI text when font metadata is inherited/stripped.
    fn looks_like_bijoy_ansi(s: &str) -> bool {
        if s.trim().is_empty() || has_unicode_bangla(s) || looks_like_english_path_or_url(s) {
            return false;
        }
        let chars: Vec<char> = s.chars().collect();
        let mut strong_hits = 0usize;
        for (i, &c) in chars.iter().enumerate() {
            if is_bijoy_special_marker(c) {
                let prev_ascii = i > 0 && chars[i - 1].is_ascii_alphabetic();
                let next_ascii = i + 1 < chars.len() && chars[i + 1].is_ascii_alphabetic();
                if prev_ascii || next_ascii {
                    strong_hits += 1;
                }
            }
        }
        if strong_hits >= 1 {
            return true;
        }
        // Detect unmistakable pure-ASCII Bijoy clusters (e.g., "evsjv", "XvKv", "weZiYt", "gqbvgwZ")
        // that never occur in English words.
        let mut ascii_hits = 0usize;
        for w in s.split_whitespace() {
            if w.len() >= 3
                && (w.contains("evsj")
                    || w.contains("XvKv")
                    || w.contains("Mjd")
                    || w.contains("wewR")
                    || w.contains("weIG")
                    || w.contains("Uvjv")
                    || w.contains("NvUv")
                    || w.contains("gqbv")
                    || w.contains("mvfv")
                    || w.contains("kvnx")
                    || w.contains("iscy")
                    || w.contains("MvRx")
                    || w.contains("weZiY")
                    || w.ends_with("Yt")
                    || w.ends_with("gt")
                    || w.ends_with("bt")
                    || (w.contains("w") && w.contains("v") && w.chars().any(|c| c.is_ascii_uppercase()) && w.chars().any(|c| c.is_ascii_lowercase()) && !w.chars().next().is_some_and(|c| c.is_ascii_uppercase())))
            {
                ascii_hits += 1;
            }
        }
        ascii_hits >= 1
    }

    fn is_bangla_consonant(c: char) -> bool {
        ('\u{0995}'..='\u{09B9}').contains(&c) || ('\u{09DC}'..='\u{09DF}').contains(&c)
    }

    fn is_pre_base_kar(c: char) -> bool {
        matches!(c, 'ি' | 'ে' | 'ৈ')
    }

    fn map_bijoy_char(c: char, convert_digits: bool) -> Option<&'static str> {
        if convert_digits {
            match c {
                '0' => return Some("০"),
                '1' => return Some("১"),
                '2' => return Some("২"),
                '3' => return Some("৩"),
                '4' => return Some("৪"),
                '5' => return Some("৫"),
                '6' => return Some("৬"),
                '7' => return Some("৭"),
                '8' => return Some("৮"),
                '9' => return Some("৯"),
                _ => {}
            }
        }
        Some(match c {
            // Basic ASCII Bijoy layout (SutonnyMJ)
            'A' => "অ",
            'B' => "ই",
            'C' => "ঈ",
            'D' => "উ",
            'E' => "ঊ",
            'F' => "ঋ",
            'G' => "এ",
            'H' => "ঐ",
            'I' => "ও",
            'J' => "ঔ",
            'K' => "ক",
            'L' => "খ",
            'M' => "গ",
            'N' => "ঘ",
            'O' => "ঙ",
            'P' => "চ",
            'Q' => "ছ",
            'R' => "জ",
            'S' => "ঝ",
            'T' => "ঞ",
            'U' => "ট",
            'V' => "ঠ",
            'W' => "ড",
            'X' => "ঢ",
            'Y' => "ণ",
            'Z' => "ত",
            '_' => "থ",
            '`' => "দ",
            'a' => "ধ",
            'b' => "ন",
            'c' => "প",
            'd' => "ফ",
            'e' => "ব",
            'f' => "ভ",
            'g' => "ম",
            'h' => "য",
            'i' => "র",
            'j' => "ল",
            'k' => "শ",
            'l' => "ষ",
            'm' => "স",
            'n' => "হ",
            'o' => "ড়",
            'p' => "ঢ়",
            'q' => "য়",
            'r' => "ৎ",
            's' => "ং",
            't' => "ঃ",
            'u' => "ঁ",
            'v' => "া",
            'w' => "ি",
            'x' => "ী",
            'y' => "ু",
            'z' => "ু",
            '~' => "ূ",
            '&' => "্",
            '|' => "।",
            '$' => "৳",
            '"' => "চ্",
            // Win-1252 0x80..0x9F Bijoy characters
            '†' => "ে",
            '‡' => "ে",
            'ˆ' => "ৈ",
            '‰' => "ৈ",
            'Š' => "ৗ",
            '‹' => "ৃ",
            'Œ' => "র্",
            'Ž' => "ু",
            '‘' => "‘",
            '’' => "’",
            '“' => "“",
            '”' => "”",
            '•' => "•",
            '–' => "–",
            '—' => "—",
            '˜' => "ূ",
            '™' => "ু",
            'š' => "ন্",
            '›' => "ন্",
            'œ' => "্য",
            'ž' => "ৃ",
            'Ÿ' => "ৃ",
            // Win-1252 / Latin-1 0xA1..0xFF Bijoy conjuncts, kars & folas
            '¡' => "ঁ",
            '¢' => "্য",
            '£' => "্র",
            '¤' => "্র",
            '¥' => "্র",
            '¦' => "্ব",
            '§' => "্ম",
            '¨' => "্য",
            '©' => "র্",
            'ª' => "্র",
            '«' => "্র",
            '¬' => "্ল",
            '®' => "্ল",
            '¯' => "স",
            '°' => "ক্ক",
            '±' => "ক্ট",
            '²' => "ক্ত",
            '³' => "ক্ত",
            '´' => "ক্ল",
            'µ' => "ক্র",
            '¶' => "ক্ষ",
            '·' => "ক্স",
            '¸' => "গু",
            '¹' => "গ্ধ",
            'º' => "গ্ণ",
            '»' => "গ্ন",
            '¼' => "ঙ্ক",
            '½' => "ঙ্গ",
            '¾' => "ঙ্গ",
            '¿' => "গ্র",
            'À' => "গ্ল",
            'Á' => "ঘ্ন",
            'Â' => "ঙ্ক",
            'Ã' => "ঙ্খ",
            'Ä' => "ঙ্গ",
            'Å' => "ঙ্ঘ",
            'Æ' => "ট্ট",
            'Ç' => "চ্চ",
            'È' => "চ্ছ",
            'É' => "জ্জ",
            'Ê' => "জ্ঝ",
            'Ë' => "জ্ঞ",
            'Ì' => "জ্জ্ব",
            'Í' => "জ্র",
            'Î' => "ঞ্চ",
            'Ï' => "দ্দ",
            'Ð' => "ন্ড",
            'Ñ' => "ঞ্ছ",
            'Ò' => "ঞ্জ",
            'Ó' => "ঞ্ঝ",
            'Ô' => "ট্ট",
            'Õ' => "ড্ড",
            'Ö' => "্র",
            '×' => "ণ্ট",
            'Ø' => "ণ্ঠ",
            'Ù' => "ণ্ড",
            'Ú' => "ণ্ণ",
            'Û' => "ন্ড",
            'Ü' => "ত্ত",
            'Ý' => "ত্থ",
            'Þ' => "ত্ন",
            'ß' => "ত্ম",
            'à' => "ত্র",
            'á' => "দ্দ",
            'â' => "দ্ধ",
            'ã' => "দ্ব",
            'ä' => "দ্ম",
            'å' => "দ্র",
            'æ' => "ধ্ব",
            'ç' => "ধ্ম",
            'è' => "ন্ট",
            'é' => "ন্ঠ",
            'ê' => "ন্ড",
            'ë' => "ন্ত",
            'ì' => "ন্থ",
            'í' => "ন্দ",
            'î' => "ন্ধ",
            'ï' => "শু",
            'ð' => "ন্ন",
            'ñ' => "ন্ম",
            'ò' => "ন্স",
            'ó' => "প্ট",
            'ô' => "প্ত",
            'õ' => "প্ন",
            'ö' => "প্প",
            '÷' => "প্ল",
            'ø' => "প্স",
            'ù' => "ফ্ল",
            'ú' => "ব্জ",
            'û' => "ব্দ",
            'ü' => "ব্ধ",
            'ý' => "ব্ব",
            'þ' => "ব্ল",
            'ÿ' => "ক্ষ",
            _ => return None,
        })
    }

    fn convert_bijoy_segment(input: &str, convert_digits: bool) -> String {
        // 1. Pre-normalize common multi-character Bijoy sequences.
        let mut s = input
            .replace("Av", "আ")
            .replace("A¨v", "অ্যা")
            .replace("A¨", "অ্য")
            .replace("¨v", "্যা")
            .replace("‡`", "দে")
            .replace("†`", "দে");

        // Handle explicit `†`/`‡` + `v` / `Š` and generic single-char mapping.
        let mut raw = String::with_capacity(s.len() * 3);
        let chars: Vec<char> = s.chars().collect();
        let mut i = 0usize;
        while i < chars.len() {
            let c = chars[i];
            if ('\u{0980}'..='\u{09FF}').contains(&c) {
                raw.push(c);
                i += 1;
                continue;
            }
            // Special Bijoy vowel/ligature pairs
            if c == 'G' && i + 1 < chars.len() && chars[i + 1] == '¨' && i + 2 < chars.len() && chars[i + 2] == 'v' {
                raw.push_str("অ্যা");
                i += 3;
                continue;
            }
            if c == 'i' && i + 1 < chars.len() && chars[i + 1] == 'æ' {
                raw.push_str("রু");
                i += 2;
                continue;
            }
            if c == 'i' && i + 1 < chars.len() && chars[i + 1] == 'ƒ' {
                raw.push_str("রূ");
                i += 2;
                continue;
            }
            if c == 'ï' {
                raw.push_str("শু");
                i += 1;
                continue;
            }
            if c == 'K' && i + 1 < chars.len() && chars[i + 1] == 'z' {
                raw.push_str("কু");
                i += 2;
                continue;
            }
            if c == 'n' && i + 1 < chars.len() && chars[i + 1] == '¨' {
                raw.push_str("হ্য");
                i += 2;
                continue;
            }
            if c == 'ƒ' {
                raw.push('ূ');
                i += 1;
                continue;
            }
            if c == '„' {
                raw.push('ৃ');
                i += 1;
                continue;
            }
            if let Some(mapped) = map_bijoy_char(c, convert_digits) {
                raw.push_str(mapped);
            } else {
                raw.push(c);
            }
            i += 1;
        }
        let _ = &mut s;

        // 2. Reorder pre-base vowel signs (ি, ে, ৈ) past the following consonant cluster,
        //    and move post-base reph (র্) BEFORE the preceding consonant cluster.
        let mut out: Vec<char> = raw.chars().collect();

        // Pass A: Move pre-base kars (ি, ে, ৈ) rightwards across the consonant cluster.
        let mut idx = 0usize;
        while idx < out.len() {
            if is_pre_base_kar(out[idx]) && idx + 1 < out.len() && is_bangla_consonant(out[idx + 1]) {
                let kar = out[idx];
                // Find end of consonant cluster starting at idx + 1.
                let mut end = idx + 1;
                loop {
                    if end + 2 < out.len() && out[end + 1] == '্' && is_bangla_consonant(out[end + 2]) {
                        end += 2;
                    } else if end + 1 < out.len() && out[end + 1] == '্' && end + 2 < out.len() && out[end + 2] == 'য' {
                        end += 2;
                    } else {
                        break;
                    }
                }
                // Check if reph ("র্") immediately follows the cluster (e.g. "w" + "g" + "©" = "র্মি").
                let has_reph_after = end + 2 < out.len() && out[end + 1] == 'র' && out[end + 2] == '্';
                // Remove kar at idx, insert after cluster.
                out.remove(idx);
                let insert_at = end; // shifted left by 1 after remove(idx)
                out.insert(insert_at, kar);
                if has_reph_after {
                    // Wait for Pass B to move reph before the cluster.
                }
                idx = insert_at + 1;
            } else {
                idx += 1;
            }
        }

        // Pass B: Move Bijoy post-typed reph ('র', '্' appearing after a consonant/vowel) before its base cluster.
        // Because normal "র" + "্" + consonant can also be a valid initial reph, we only move a reph
        // that came from '©' — handle cleanly via a private sentinel first!
        // Let's re-run cleanly with sentinel '\u{E001}' for Bijoy '©' / 'Œ' reph!
        let _ = out;
        convert_bijoy_segment_exact(input, convert_digits)
    }

    fn convert_bijoy_segment_exact(input: &str, convert_digits: bool) -> String {
        const REPH_MARK: char = '\u{E001}';
        const PRE_I: char = '\u{E002}';
        const PRE_E: char = '\u{E003}';
        const PRE_OI: char = '\u{E004}';

        let pre = input
            .replace("A¨v", "অ্যা")
            .replace("Av", "আ");

        let mut raw = String::with_capacity(pre.len() * 3);
        let chars: Vec<char> = pre.chars().collect();
        let mut i = 0usize;
        while i < chars.len() {
            let c = chars[i];
            if ('\u{0980}'..='\u{09FF}').contains(&c) {
                raw.push(c);
                i += 1;
                continue;
            }
            match c {
                'w' => raw.push(PRE_I),
                '†' | '‡' => raw.push(PRE_E),
                'ˆ' | '‰' => raw.push(PRE_OI),
                '©' | 'Œ' => raw.push(REPH_MARK),
                'ƒ' => raw.push('ূ'),
                '„' => raw.push('ৃ'),
                _ => {
                    if let Some(m) = map_bijoy_char(c, convert_digits) {
                        raw.push_str(m);
                    } else {
                        raw.push(c);
                    }
                }
            }
            i += 1;
        }

        let mut v: Vec<char> = raw.chars().collect();

        // Pass 1: Move pre-base kar sentinels (PRE_I / PRE_E / PRE_OI) past the consonant cluster.
        let mut idx = 0usize;
        while idx < v.len() {
            if matches!(v[idx], PRE_I | PRE_E | PRE_OI) {
                let kar = match v[idx] {
                    PRE_I => 'ি',
                    PRE_E => 'ে',
                    _ => 'ৈ',
                };
                if idx + 1 < v.len() && is_bangla_consonant(v[idx + 1]) {
                    let mut end = idx + 1;
                    // Consume conjunct chain: C (্ C)*
                    while end + 2 < v.len() && v[end + 1] == '্' && is_bangla_consonant(v[end + 2]) {
                        end += 2;
                    }
                    // Also handle trailing virama+ya/ra if produced by fola (already covered by is_bangla_consonant)
                    v.remove(idx);
                    // Now cluster ends at `end - 1`, so insert right after it at `end`.
                    v.insert(end, kar);
                    idx = end + 1;
                    continue;
                } else {
                    v[idx] = kar;
                }
            }
            idx += 1;
        }

        // Pass 2: Move REPH_MARK ('©') backward before the preceding consonant cluster (skipping any vowel sign attached to it).
        let mut idx = 0usize;
        while idx < v.len() {
            if v[idx] == REPH_MARK {
                v.remove(idx);
                let mut pos = idx;
                // Skip backward over any trailing vowel sign / nukta / candrabindu attached to the base.
                while pos > 0 && matches!(v[pos - 1], 'া' | 'ি' | 'ী' | 'ু' | 'ূ' | 'ৃ' | 'ে' | 'ৈ' | 'ো' | 'ৌ' | 'ৗ' | 'ঁ') {
                    pos -= 1;
                }
                // Walk backward across the consonant cluster: C (্ C)*
                if pos > 0 && is_bangla_consonant(v[pos - 1]) {
                    pos -= 1;
                    while pos >= 2 && v[pos - 1] == '্' && is_bangla_consonant(v[pos - 2]) {
                        pos -= 2;
                    }
                }
                v.insert(pos, 'র');
                v.insert(pos + 1, '্');
                idx += 2;
                continue;
            }
            idx += 1;
        }

        // Pass 3: Combine split two-part Bangla vowels: 'ে' + 'া' -> 'ো', 'ে' + 'ৗ' -> 'ৌ', 'অ' + 'া' -> 'আ'.
        let mut final_str = String::with_capacity(v.len() * 3);
        let mut k = 0usize;
        while k < v.len() {
            if k + 1 < v.len() && v[k] == 'ে' && v[k + 1] == 'া' {
                final_str.push('ো');
                k += 2;
            } else if k + 1 < v.len() && v[k] == 'ে' && v[k + 1] == 'ৗ' {
                final_str.push('ৌ');
                k += 2;
            } else if k + 1 < v.len() && v[k] == 'অ' && v[k + 1] == 'া' {
                final_str.push('আ');
                k += 2;
            } else {
                final_str.push(v[k]);
                k += 1;
            }
        }
        final_str
    }

    /// Converts a run's text while keeping U+FFFC inline object placeholders and control chars intact.
    fn convert_run_preserving_controls(text: &str, convert_digits: bool) -> String {
        let mut out = String::with_capacity(text.len() * 3);
        let mut seg_start = 0usize;
        for (byte_idx, ch) in text.char_indices() {
            if matches!(ch, '\u{FFFC}' | '\t' | '\n' | '\r' | '\u{000C}' | '\u{000E}') {
                if byte_idx > seg_start {
                    out.push_str(&convert_bijoy_segment(&text[seg_start..byte_idx], convert_digits));
                }
                out.push(ch);
                seg_start = byte_idx + ch.len_utf8();
            }
        }
        if seg_start < text.len() {
            out.push_str(&convert_bijoy_segment(&text[seg_start..], convert_digits));
        }
        out
    }

    fn convert_paragraph_bijoy(para: &mut Paragraph, mode: &str) {
        if mode == "off" || para.text.is_empty() {
            return;
        }
        if para.runs.is_empty() {
            let should = mode == "force" || looks_like_bijoy_ansi(&para.text);
            if should && !has_unicode_bangla(&para.text) {
                para.text = convert_run_preserving_controls(&para.text, mode == "force");
                para.rev = wordcraft_doc::para::next_rev();
            }
            return;
        }

        // Verify run byte boundaries before editing.
        let mut total = 0usize;
        for r in &para.runs {
            total = total.saturating_add(r.len);
            if total > para.text.len() || !para.text.is_char_boundary(total) {
                return;
            }
        }
        if total != para.text.len() {
            return;
        }

        let para_has_bijoy_signal = mode == "force"
            || para.runs.iter().any(|r| {
                r.props.font.as_deref().is_some_and(is_bijoy_font_name)
                    || r.props.sym_font.as_deref().is_some_and(is_bijoy_font_name)
            })
            || looks_like_bijoy_ansi(&para.text);

        if !para_has_bijoy_signal {
            return;
        }

        let old_text = para.text.clone();
        let mut new_text = String::with_capacity(old_text.len() * 2);
        let mut new_runs: Vec<Run> = Vec::with_capacity(para.runs.len());
        let mut pos = 0usize;
        let mut changed = false;

        for run in &para.runs {
            let slice = &old_text[pos..pos + run.len];
            pos += run.len;

            let explicit_bijoy_font = run.props.font.as_deref().is_some_and(is_bijoy_font_name)
                || run.props.sym_font.as_deref().is_some_and(is_bijoy_font_name);

            let should_convert = if has_unicode_bangla(slice) {
                false
            } else if mode == "force" {
                !looks_like_english_path_or_url(slice)
            } else if explicit_bijoy_font {
                true
            } else {
                looks_like_bijoy_ansi(slice)
            };

            let mut updated_run = run.clone();
            if should_convert {
                let converted = convert_run_preserving_controls(slice, explicit_bijoy_font || mode == "force");
                if converted != slice {
                    changed = true;
                }
                updated_run.len = converted.len();
                updated_run.props.font = Some("Noto Sans Bengali".to_string());
                if updated_run.props.sym_font.as_deref().is_some_and(is_bijoy_font_name) {
                    updated_run.props.sym_font = None;
                }
                new_text.push_str(&converted);
            } else {
                updated_run.len = slice.len();
                new_text.push_str(slice);
            }
            new_runs.push(updated_run);
        }

        if changed {
            para.text = new_text;
            para.runs = new_runs;
            para.rev = wordcraft_doc::para::next_rev();
        }
    }

    fn convert_blocks_bijoy(blocks: &mut Blocks, mode: &str) {
        for block_arc in blocks.iter_mut() {
            match Arc::make_mut(block_arc) {
                Block::Para(p) => convert_paragraph_bijoy(p, mode),
                Block::Table(t) => {
                    for row in &mut t.rows {
                        for cell in &mut row.cells {
                            convert_blocks_bijoy(&mut cell.blocks, mode);
                        }
                    }
                }
            }
        }
    }

    pub fn convert_word_to_pdf(
        input_path: &str,
        output_path: &str,
        font_dir: &str,
        bijoy_mode: &str,
    ) -> Result<(), String> {
        ensure_fonts_ready(font_dir);

        let mut doc: Document = wordcraft_engine::io::open_path(Path::new(input_path))
            .map_err(|e| format!("open_path failed: {e}"))?;

        if bijoy_mode != "off" {
            convert_blocks_bijoy(&mut doc.body, bijoy_mode);
        }

        wordcraft_engine::io::save_path(Path::new(output_path), &doc)
            .map_err(|e| format!("save_path failed: {e}"))?;

        Ok(())
    }

    // ------------------------------------------------------------------------
    // RUST MARKDOWN ENGINE (pulldown-cmark -> flat JSON blocks for LazyColumn)
    // ------------------------------------------------------------------------

    pub fn parse_markdown_file(input_path: &str) -> Result<Value, String> {
        let bytes = std::fs::read(input_path)
            .map_err(|e| format!("Failed to read Markdown file: {e}"))?;
        let markdown = String::from_utf8_lossy(&bytes);

        let mut options = Options::empty();
        options.insert(Options::ENABLE_TABLES);
        options.insert(Options::ENABLE_STRIKETHROUGH);
        options.insert(Options::ENABLE_TASKLISTS);

        let parser = Parser::new_ext(&markdown, options);

        let mut blocks: Vec<Value> = Vec::new();
        let mut cur_spans: Vec<Value> = Vec::new();

        let mut bold = false;
        let mut italic = false;
        let mut strike = false;
        let mut link_url = String::new();

        let mut in_heading: Option<u8> = None;
        let mut in_code = false;
        let mut code_lang = String::new();
        let mut code_buf = String::new();
        let mut quote_depth = 0usize;

        let mut list_stack: Vec<(bool, u64)> = Vec::new();
        let mut in_item = false;
        let mut item_checked: Option<bool> = None;

        let mut in_table = false;
        let mut in_table_head = false;
        let mut table_headers: Vec<String> = Vec::new();
        let mut table_rows: Vec<Vec<String>> = Vec::new();
        let mut cur_row: Vec<String> = Vec::new();
        let mut cur_cell = String::new();

        let push_span = |spans: &mut Vec<Value>, text: &str, b: bool, i: bool, c: bool, s: bool, u: &str| {
            if text.is_empty() {
                return;
            }
            spans.push(json!({
                "t": text,
                "b": b,
                "i": i,
                "c": c,
                "s": s,
                "u": u,
            }));
        };

        let flush_spans_as_block = |blocks: &mut Vec<Value>,
                                    spans: &mut Vec<Value>,
                                    in_heading: Option<u8>,
                                    quote_depth: usize,
                                    in_item: bool,
                                    list_stack: &Vec<(bool, u64)>,
                                    item_checked: &mut Option<bool>| {
            if spans.is_empty() {
                return;
            }
            let taken = std::mem::take(spans);
            if let Some(lvl) = in_heading {
                blocks.push(json!({ "type": "heading", "level": lvl, "spans": taken }));
            } else if in_item {
                let (ordered, idx) = list_stack.last().copied().unwrap_or((false, 1));
                let depth = list_stack.len().saturating_sub(1);
                blocks.push(json!({
                    "type": "list_item",
                    "ordered": ordered,
                    "index": idx,
                    "depth": depth,
                    "checked": item_checked.take(),
                    "spans": taken,
                }));
            } else if quote_depth > 0 {
                blocks.push(json!({ "type": "quote", "depth": quote_depth, "spans": taken }));
            } else {
                blocks.push(json!({ "type": "paragraph", "spans": taken }));
            }
        };

        for event in parser {
            match event {
                Event::Start(tag) => match tag {
                    Tag::Heading { level, .. } => {
                        let lvl = match level {
                            HeadingLevel::H1 => 1,
                            HeadingLevel::H2 => 2,
                            HeadingLevel::H3 => 3,
                            HeadingLevel::H4 => 4,
                            HeadingLevel::H5 => 5,
                            HeadingLevel::H6 => 6,
                        };
                        in_heading = Some(lvl);
                        cur_spans.clear();
                    }
                    Tag::Paragraph => {
                        if !in_item {
                            cur_spans.clear();
                        }
                    }
                    Tag::BlockQuote(_) => {
                        quote_depth += 1;
                    }
                    Tag::CodeBlock(kind) => {
                        flush_spans_as_block(
                            &mut blocks,
                            &mut cur_spans,
                            in_heading,
                            quote_depth,
                            in_item,
                            &list_stack,
                            &mut item_checked,
                        );
                        in_code = true;
                        code_buf.clear();
                        code_lang = match kind {
                            CodeBlockKind::Fenced(lang) => lang
                                .split_whitespace()
                                .next()
                                .unwrap_or("")
                                .trim()
                                .to_string(),
                            CodeBlockKind::Indented => String::new(),
                        };
                    }
                    Tag::List(start) => {
                        flush_spans_as_block(
                            &mut blocks,
                            &mut cur_spans,
                            in_heading,
                            quote_depth,
                            in_item,
                            &list_stack,
                            &mut item_checked,
                        );
                        match start {
                            Some(n) => list_stack.push((true, n.saturating_sub(1))),
                            None => list_stack.push((false, 0)),
                        }
                    }
                    Tag::Item => {
                        if let Some(top) = list_stack.last_mut() {
                            top.1 = top.1.saturating_add(1);
                        }
                        in_item = true;
                        item_checked = None;
                        cur_spans.clear();
                    }
                    Tag::Table(_) => {
                        in_table = true;
                        table_headers.clear();
                        table_rows.clear();
                    }
                    Tag::TableHead => {
                        in_table_head = true;
                        cur_row.clear();
                    }
                    Tag::TableRow => {
                        cur_row.clear();
                    }
                    Tag::TableCell => {
                        cur_cell.clear();
                    }
                    Tag::Strong => bold = true,
                    Tag::Emphasis => italic = true,
                    Tag::Strikethrough => strike = true,
                    Tag::Link { dest_url, .. } | Tag::Image { dest_url, .. } => {
                        link_url = dest_url.to_string();
                    }
                    _ => {}
                },
                Event::End(tag_end) => match tag_end {
                    TagEnd::Heading(_) => {
                        flush_spans_as_block(
                            &mut blocks,
                            &mut cur_spans,
                            in_heading,
                            quote_depth,
                            false,
                            &list_stack,
                            &mut item_checked,
                        );
                        in_heading = None;
                    }
                    TagEnd::Paragraph => {
                        flush_spans_as_block(
                            &mut blocks,
                            &mut cur_spans,
                            None,
                            quote_depth,
                            in_item,
                            &list_stack,
                            &mut item_checked,
                        );
                    }
                    TagEnd::BlockQuote(_) => {
                        flush_spans_as_block(
                            &mut blocks,
                            &mut cur_spans,
                            None,
                            quote_depth,
                            false,
                            &list_stack,
                            &mut item_checked,
                        );
                        quote_depth = quote_depth.saturating_sub(1);
                    }
                    TagEnd::CodeBlock => {
                        let trimmed = code_buf.trim_end_matches('\n').to_string();
                        blocks.push(json!({
                            "type": "code",
                            "lang": code_lang,
                            "text": trimmed,
                        }));
                        in_code = false;
                        code_buf.clear();
                        code_lang.clear();
                    }
                    TagEnd::Item => {
                        flush_spans_as_block(
                            &mut blocks,
                            &mut cur_spans,
                            None,
                            quote_depth,
                            true,
                            &list_stack,
                            &mut item_checked,
                        );
                        in_item = false;
                        item_checked = None;
                    }
                    TagEnd::List(_) => {
                        list_stack.pop();
                    }
                    TagEnd::TableCell => {
                        cur_row.push(std::mem::take(&mut cur_cell).trim().to_string());
                    }
                    TagEnd::TableHead => {
                        table_headers = std::mem::take(&mut cur_row);
                        in_table_head = false;
                    }
                    TagEnd::TableRow => {
                        if !in_table_head {
                            table_rows.push(std::mem::take(&mut cur_row));
                        }
                    }
                    TagEnd::Table => {
                        blocks.push(json!({
                            "type": "table",
                            "headers": std::mem::take(&mut table_headers),
                            "rows": std::mem::take(&mut table_rows),
                        }));
                        in_table = false;
                    }
                    TagEnd::Strong => bold = false,
                    TagEnd::Emphasis => italic = false,
                    TagEnd::Strikethrough => strike = false,
                    TagEnd::Link | TagEnd::Image => link_url.clear(),
                    _ => {}
                },
                Event::Text(text) => {
                    if in_code {
                        code_buf.push_str(&text);
                    } else if in_table {
                        cur_cell.push_str(&text);
                    } else {
                        push_span(&mut cur_spans, &text, bold, italic, false, strike, &link_url);
                    }
                }
                Event::Code(code) => {
                    if in_table {
                        cur_cell.push_str(&code);
                    } else {
                        push_span(&mut cur_spans, &code, bold, italic, true, strike, &link_url);
                    }
                }
                Event::SoftBreak => {
                    if in_code {
                        code_buf.push('\n');
                    } else if in_table {
                        cur_cell.push(' ');
                    } else {
                        push_span(&mut cur_spans, " ", bold, italic, false, strike, &link_url);
                    }
                }
                Event::HardBreak => {
                    if in_code {
                        code_buf.push('\n');
                    } else if in_table {
                        cur_cell.push('\n');
                    } else {
                        push_span(&mut cur_spans, "\n", bold, italic, false, strike, &link_url);
                    }
                }
                Event::Rule => {
                    flush_spans_as_block(
                        &mut blocks,
                        &mut cur_spans,
                        None,
                        quote_depth,
                        in_item,
                        &list_stack,
                        &mut item_checked,
                    );
                    blocks.push(json!({ "type": "rule" }));
                }
                Event::TaskListMarker(checked) => {
                    item_checked = Some(checked);
                }
                Event::Html(h) | Event::InlineHtml(h) => {
                    if in_code {
                        code_buf.push_str(&h);
                    }
                }
                _ => {}
            }
        }

        flush_spans_as_block(
            &mut blocks,
            &mut cur_spans,
            in_heading,
            quote_depth,
            in_item,
            &list_stack,
            &mut item_checked,
        );

        Ok(json!({
            "ok": true,
            "blockCount": blocks.len(),
            "blocks": blocks,
        }))
    }

    // ------------------------------------------------------------------------
    // RUST INDEXED LARGE TXT ENGINE (Instant Open + Streaming Search)
    // ------------------------------------------------------------------------

    pub fn index_text_file(input_path: &str, lines_per_chunk: usize) -> Result<Value, String> {
        let chunk_lines = lines_per_chunk.clamp(10, 500);
        let file = File::open(input_path).map_err(|e| format!("Failed to open text file: {e}"))?;
        let file_size = file.metadata().map(|m| m.len()).unwrap_or(0);
        let mut reader = BufReader::with_capacity(64 * 1024, file);

        let mut offsets: Vec<u64> = Vec::new();
        offsets.push(0);

        let mut total_lines: u64 = 0;
        let mut cur_offset: u64 = 0;
        let mut buf = Vec::with_capacity(1024);

        loop {
            buf.clear();
            let n = reader
                .read_until(b'\n', &mut buf)
                .map_err(|e| format!("Error indexing text file: {e}"))?;
            if n == 0 {
                break;
            }
            cur_offset += n as u64;
            total_lines += 1;
            if (total_lines as usize) % chunk_lines == 0 && cur_offset < file_size {
                offsets.push(cur_offset);
            }
        }
        offsets.push(file_size);

        let chunk_count = offsets.len().saturating_sub(1);
        Ok(json!({
            "ok": true,
            "fileSize": file_size,
            "totalLines": total_lines,
            "chunkCount": chunk_count,
            "offsets": offsets,
        }))
    }

    pub fn read_text_chunk(input_path: &str, start_offset: u64, end_offset: u64) -> Result<String, String> {
        if end_offset <= start_offset {
            return Ok(String::new());
        }
        let len = (end_offset - start_offset).min(2 * 1024 * 1024) as usize;
        let mut file = File::open(input_path).map_err(|e| format!("Failed to open text file: {e}"))?;
        file.seek(SeekFrom::Start(start_offset))
            .map_err(|e| format!("Failed to seek text file: {e}"))?;
        let mut buf = vec![0u8; len];
        let mut read_total = 0usize;
        while read_total < len {
            let n = file
                .read(&mut buf[read_total..])
                .map_err(|e| format!("Failed to read text chunk: {e}"))?;
            if n == 0 {
                break;
            }
            read_total += n;
        }
        buf.truncate(read_total);
        // Strip UTF-8 BOM if reading from byte 0.
        let slice = if start_offset == 0 && buf.starts_with(&[0xEF, 0xBB, 0xBF]) {
            &buf[3..]
        } else {
            &buf[..]
        };
        Ok(String::from_utf8_lossy(slice)
            .trim_end_matches(&['\r', '\n'][..])
            .to_string())
    }

    pub fn search_text_file(
        input_path: &str,
        query: &str,
        lines_per_chunk: usize,
        max_results: usize,
    ) -> Result<Value, String> {
        let needle = query.trim().to_lowercase();
        if needle.is_empty() {
            return Ok(json!({ "ok": true, "matches": [] }));
        }
        let chunk_lines = lines_per_chunk.clamp(10, 500);
        let limit = max_results.clamp(1, 500);
        let file = File::open(input_path).map_err(|e| format!("Failed to open text file: {e}"))?;
        let mut reader = BufReader::with_capacity(64 * 1024, file);

        let mut matches: Vec<Value> = Vec::new();
        let mut line_num: usize = 0;
        let mut buf = Vec::with_capacity(1024);

        loop {
            buf.clear();
            let n = reader
                .read_until(b'\n', &mut buf)
                .map_err(|e| format!("Error searching text file: {e}"))?;
            if n == 0 {
                break;
            }
            let line = String::from_utf8_lossy(&buf);
            if line.to_lowercase().contains(&needle) {
                let preview: String = line.trim().chars().take(120).collect();
                matches.push(json!({
                    "chunkIndex": line_num / chunk_lines,
                    "lineNumber": line_num + 1,
                    "preview": preview,
                }));
                if matches.len() >= limit {
                    break;
                }
            }
            line_num += 1;
        }

        Ok(json!({
            "ok": true,
            "matchCount": matches.len(),
            "matches": matches,
        }))
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_WordNativeBridge_nativeConvertToPdfWithOptions(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    font_dir: JString,
    bijoy_mode: JString,
) -> jstring {
    let result: Result<(), String> = (|| {
        let input = batch_b_engines::read_jstr(&mut env, &input_path)?;
        let output = batch_b_engines::read_jstr(&mut env, &output_path)?;
        let fonts = batch_b_engines::read_jstr(&mut env, &font_dir)?;
        let mode = batch_b_engines::read_jstr(&mut env, &bijoy_mode)?;

        std::panic::catch_unwind(AssertUnwindSafe(|| {
            batch_b_engines::convert_word_to_pdf(&input, &output, &fonts, &mode)
        }))
        .map_err(|_| "native panic inside WordCraft engine".to_string())?
    })();

    let message = result.err().unwrap_or_default();
    batch_b_engines::to_jstr(&mut env, &message)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_WordNativeBridge_nativeParseMarkdownFile(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
) -> jstring {
    let payload = match batch_b_engines::read_jstr(&mut env, &input_path) {
        Ok(path) => match std::panic::catch_unwind(AssertUnwindSafe(|| {
            batch_b_engines::parse_markdown_file(&path)
        })) {
            Ok(Ok(v)) => v.to_string(),
            Ok(Err(e)) => json!({ "ok": false, "error": e }).to_string(),
            Err(_) => json!({ "ok": false, "error": "native panic parsing Markdown" }).to_string(),
        },
        Err(e) => json!({ "ok": false, "error": e }).to_string(),
    };
    batch_b_engines::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_WordNativeBridge_nativeIndexTextFile(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    lines_per_chunk: jint,
) -> jstring {
    let payload = match batch_b_engines::read_jstr(&mut env, &input_path) {
        Ok(path) => match std::panic::catch_unwind(AssertUnwindSafe(|| {
            batch_b_engines::index_text_file(&path, lines_per_chunk.max(10) as usize)
        })) {
            Ok(Ok(v)) => v.to_string(),
            Ok(Err(e)) => json!({ "ok": false, "error": e }).to_string(),
            Err(_) => json!({ "ok": false, "error": "native panic indexing text file" }).to_string(),
        },
        Err(e) => json!({ "ok": false, "error": e }).to_string(),
    };
    batch_b_engines::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_WordNativeBridge_nativeReadTextChunk(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    start_offset: jni::sys::jlong,
    end_offset: jni::sys::jlong,
) -> jstring {
    let text = match batch_b_engines::read_jstr(&mut env, &input_path) {
        Ok(path) => match std::panic::catch_unwind(AssertUnwindSafe(|| {
            batch_b_engines::read_text_chunk(
                &path,
                start_offset.max(0) as u64,
                end_offset.max(0) as u64,
            )
        })) {
            Ok(Ok(s)) => s,
            _ => String::new(),
        },
        Err(_) => String::new(),
    };
    batch_b_engines::to_jstr(&mut env, &text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_WordNativeBridge_nativeSearchTextFile(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    query: JString,
    lines_per_chunk: jint,
    max_results: jint,
) -> jstring {
    let payload = (|| -> Result<Value, String> {
        let path = batch_b_engines::read_jstr(&mut env, &input_path)?;
        let q = batch_b_engines::read_jstr(&mut env, &query)?;
        std::panic::catch_unwind(AssertUnwindSafe(|| {
            batch_b_engines::search_text_file(
                &path,
                &q,
                lines_per_chunk.max(10) as usize,
                max_results.max(1) as usize,
            )
        }))
        .map_err(|_| "native panic searching text file".to_string())?
    })();
    let out = match payload {
        Ok(v) => v.to_string(),
        Err(e) => json!({ "ok": false, "error": e }).to_string(),
    };
    batch_b_engines::to_jstr(&mut env, &out)
}

// ============================================================================
// 7. PDF TOOLKIT (Fill & Sign + True Redact with BFS Object Scrub)
// ============================================================================

mod pdf_toolkit_phase2 {
    use jni::JNIEnv;
    use jni::objects::JString;
    use jni::sys::jstring;
    use lopdf::{Dictionary, Document, Object, ObjectId, Stream, StringFormat, dictionary};
    use serde_json::{Value, json};
    use std::collections::{BTreeMap, HashSet, VecDeque};
    use std::time::{SystemTime, UNIX_EPOCH};

    pub fn read_jstr(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
        env.get_string(s)
            .map(Into::into)
            .map_err(|e| format!("invalid JNI string: {e}"))
    }

    pub fn to_jstr(env: &mut JNIEnv, s: &str) -> jstring {
        env.new_string(s)
            .expect("failed to allocate JNI return string")
            .into_raw()
    }

    fn is_password_error(msg: &str) -> bool {
        let lower = msg.to_ascii_lowercase();
        lower.contains("decrypt")
            || lower.contains("password")
            || lower.contains("encrypt")
            || lower.contains("auth")
    }

    fn load_doc(input_path: &str, password: &str) -> Result<Document, (bool, String)> {
        if password.is_empty() {
            match Document::load(input_path) {
                Ok(doc) => {
                    if doc.is_encrypted() {
                        Err((true, "This PDF requires a password.".into()))
                    } else {
                        Ok(doc)
                    }
                }
                Err(e) => {
                    let msg = format!("{e}");
                    if is_password_error(&msg) {
                        Err((true, "This PDF requires a password.".into()))
                    } else {
                        Err((false, format!("Failed to open PDF: {msg}")))
                    }
                }
            }
        } else {
            match Document::load_with_password(input_path, password) {
                Ok(mut doc) => {
                    if doc.is_encrypted() {
                        if let Err(e) = doc.decrypt(password) {
                            return Err((true, format!("Incorrect password ({e}).")));
                        }
                    }
                    Ok(doc)
                }
                Err(e) => {
                    let msg = format!("{e}");
                    if is_password_error(&msg) {
                        Err((true, "Incorrect password.".into()))
                    } else {
                        Err((false, format!("Failed to open PDF: {msg}")))
                    }
                }
            }
        }
    }

    fn strip_encrypt_trailer(doc: &mut Document) {
        if let Some(Object::Reference(enc_id)) = doc.trailer.remove(b"Encrypt") {
            doc.objects.remove(&enc_id);
        }
    }

    fn save_doc(doc: &mut Document, output_path: &str) -> Result<(), String> {
        if let Some(parent) = std::path::Path::new(output_path).parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        doc.save(output_path)
            .map(|_| ())
            .map_err(|e| format!("Failed to save PDF: {e}"))
    }

    fn obj_as_f32(obj: &Object) -> Option<f32> {
        match obj {
            Object::Real(v) => Some(*v as f32),
            Object::Integer(v) => Some(*v as f32),
            _ => None,
        }
    }

    fn obj_as_bytes(obj: &Object) -> Option<&[u8]> {
        match obj {
            Object::String(b, _) => Some(b.as_slice()),
            Object::Name(b) => Some(b.as_slice()),
            _ => None,
        }
    }

    fn parse_hex_color(hex: &str, default: (f32, f32, f32)) -> (f32, f32, f32) {
        let s = hex.trim().trim_start_matches('#');
        let s = if s.len() == 8 { &s[2..] } else { s };
        if s.len() != 6 {
            return default;
        }
        let r = u8::from_str_radix(&s[0..2], 16).ok();
        let g = u8::from_str_radix(&s[2..4], 16).ok();
        let b = u8::from_str_radix(&s[4..6], 16).ok();
        match (r, g, b) {
            (Some(r), Some(g), Some(b)) => (r as f32 / 255.0, g as f32 / 255.0, b as f32 / 255.0),
            _ => default,
        }
    }

    fn pdf_escape(text: &str) -> String {
        let mut out = String::with_capacity(text.len() + 8);
        for ch in text.chars() {
            match ch {
                '\\' => out.push_str("\\\\"),
                '(' => out.push_str("\\("),
                ')' => out.push_str("\\)"),
                '\r' | '\n' => out.push(' '),
                c if (c as u32) >= 32 && (c as u32) <= 126 => out.push(c),
                _ => out.push('?'),
            }
        }
        out
    }

    fn resolve_box_from_obj(doc: &Document, obj: &Object) -> Option<[f32; 4]> {
        let resolved = match obj {
            Object::Reference(id) => doc.objects.get(id)?,
            other => other,
        };
        let arr = resolved.as_array().ok()?;
        if arr.len() < 4 {
            return None;
        }
        let x0 = obj_as_f32(&arr[0])?;
        let y0 = obj_as_f32(&arr[1])?;
        let x1 = obj_as_f32(&arr[2])?;
        let y1 = obj_as_f32(&arr[3])?;
        Some([x0.min(x1), y0.min(y1), x0.max(x1), y0.max(y1)])
    }

    fn resolve_page_box(doc: &Document, page_id: ObjectId) -> [f32; 4] {
        let mut cur = Some(page_id);
        for _ in 0..32 {
            let Some(id) = cur else { break };
            let Ok(dict) = doc.get_dictionary(id) else { break };
            if let Ok(obj) = dict.get(b"CropBox") {
                if let Some(b) = resolve_box_from_obj(doc, obj) {
                    return b;
                }
            }
            if let Ok(obj) = dict.get(b"MediaBox") {
                if let Some(b) = resolve_box_from_obj(doc, obj) {
                    return b;
                }
            }
            cur = dict.get(b"Parent").ok().and_then(|p| p.as_reference().ok());
        }
        [0.0, 0.0, 595.28, 841.89]
    }

    fn resolve_page_rotate(doc: &Document, page_id: ObjectId) -> i32 {
        let mut cur = Some(page_id);
        for _ in 0..32 {
            let Some(id) = cur else { break };
            let Ok(dict) = doc.get_dictionary(id) else { break };
            if let Ok(obj) = dict.get(b"Rotate") {
                if let Some(v) = obj_as_f32(obj) {
                    let r = (v as i32 % 360 + 360) % 360;
                    return match r {
                        90 | 180 | 270 => r,
                        _ => 0,
                    };
                }
            }
            cur = dict.get(b"Parent").ok().and_then(|p| p.as_reference().ok());
        }
        0
    }

    fn resolve_page_resources(doc: &Document, page_id: ObjectId) -> Dictionary {
        let mut cur = Some(page_id);
        for _ in 0..32 {
            let Some(id) = cur else { break };
            let Ok(dict) = doc.get_dictionary(id) else { break };
            if let Ok(res_obj) = dict.get(b"Resources") {
                match res_obj {
                    Object::Dictionary(d) => return d.clone(),
                    Object::Reference(rid) => {
                        if let Ok(d) = doc.get_dictionary(*rid) {
                            return d.clone();
                        }
                    }
                    _ => {}
                }
            }
            cur = dict.get(b"Parent").ok().and_then(|p| p.as_reference().ok());
        }
        Dictionary::new()
    }

    fn get_subdict_cloned(doc: &Document, parent: &Dictionary, key: &[u8]) -> Dictionary {
        match parent.get(key) {
            Ok(Object::Dictionary(d)) => d.clone(),
            Ok(Object::Reference(rid)) => doc.get_dictionary(*rid).cloned().unwrap_or_default(),
            _ => Dictionary::new(),
        }
    }

    fn visual_to_page_cm(b: [f32; 4], rot: i32) -> (f32, f32, String) {
        let (x0, y0, x1, y1) = (b[0], b[1], b[2], b[3]);
        let bw = (x1 - x0).max(1.0);
        let bh = (y1 - y0).max(1.0);
        match rot {
            90 => (bh, bw, format!("0 1 -1 0 {:.3} {:.3} cm\n", x1, y0)),
            180 => (bw, bh, format!("-1 0 0 -1 {:.3} {:.3} cm\n", x1, y1)),
            270 => (bh, bw, format!("0 -1 1 0 {:.3} {:.3} cm\n", x0, y1)),
            _ => (bw, bh, format!("1 0 0 1 {:.3} {:.3} cm\n", x0, y0)),
        }
    }

    fn add_font_to_page(doc: &mut Document, page_id: ObjectId, font_key: &str, base_font: &str) {
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font",
            "Subtype" => "Type1",
            "BaseFont" => base_font,
            "Encoding" => "WinAnsiEncoding",
        });
        let mut res = resolve_page_resources(doc, page_id);
        let mut font_dict = get_subdict_cloned(doc, &res, b"Font");
        font_dict.set(font_key, Object::Reference(font_id));
        res.set("Font", Object::Dictionary(font_dict));
        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Resources", Object::Dictionary(res));
        }
    }

    fn add_xobject_to_page(doc: &mut Document, page_id: ObjectId, xobj_key: &str, xobj_id: ObjectId) {
        let mut res = resolve_page_resources(doc, page_id);
        let mut xobj_dict = get_subdict_cloned(doc, &res, b"XObject");
        xobj_dict.set(xobj_key, Object::Reference(xobj_id));
        res.set("XObject", Object::Dictionary(xobj_dict));
        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Resources", Object::Dictionary(res));
        }
    }

    fn append_overlay_stream(
        doc: &mut Document,
        page_id: ObjectId,
        overlay_bytes: Vec<u8>,
        tag: &str,
    ) -> Result<(), String> {
        let mut overlay_dict = dictionary! {
            "LeafpressTag" => Object::String(tag.as_bytes().to_vec(), StringFormat::Literal),
        };
        overlay_dict.set("Length", overlay_bytes.len() as i64);
        let mut overlay_stream = Stream::new(overlay_dict, overlay_bytes);
        let _ = overlay_stream.compress();
        let overlay_id = doc.add_object(overlay_stream);

        let existing_contents = doc
            .get_dictionary(page_id)
            .ok()
            .and_then(|d| d.get(b"Contents").ok().cloned());

        let new_array: Vec<Object> = match existing_contents {
            None => vec![Object::Reference(overlay_id)],
            Some(Object::Reference(cid)) => {
                let q_id = doc.add_object(Stream::new(
                    dictionary! { "LeafpressWrap" => Object::String(b"Start".to_vec(), StringFormat::Literal) },
                    b"q\n".to_vec(),
                ));
                let cap_q_id = doc.add_object(Stream::new(
                    dictionary! { "LeafpressWrap" => Object::String(b"End".to_vec(), StringFormat::Literal) },
                    b"Q\n".to_vec(),
                ));
                vec![
                    Object::Reference(q_id),
                    Object::Reference(cid),
                    Object::Reference(cap_q_id),
                    Object::Reference(overlay_id),
                ]
            }
            Some(Object::Array(mut arr)) => {
                let already_wrapped = arr
                    .first()
                    .and_then(|o| o.as_reference().ok())
                    .and_then(|id| doc.objects.get(&id))
                    .and_then(|o| o.as_stream().ok())
                    .and_then(|s| s.dict.get(b"LeafpressWrap").ok())
                    .and_then(obj_as_bytes)
                    == Some(b"Start");
                if already_wrapped {
                    arr.push(Object::Reference(overlay_id));
                    arr
                } else {
                    let q_id = doc.add_object(Stream::new(
                        dictionary! { "LeafpressWrap" => Object::String(b"Start".to_vec(), StringFormat::Literal) },
                        b"q\n".to_vec(),
                    ));
                    let cap_q_id = doc.add_object(Stream::new(
                        dictionary! { "LeafpressWrap" => Object::String(b"End".to_vec(), StringFormat::Literal) },
                        b"Q\n".to_vec(),
                    ));
                    let mut wrapped = Vec::with_capacity(arr.len() + 3);
                    wrapped.push(Object::Reference(q_id));
                    wrapped.extend(arr);
                    wrapped.push(Object::Reference(cap_q_id));
                    wrapped.push(Object::Reference(overlay_id));
                    wrapped
                }
            }
            Some(_) => vec![Object::Reference(overlay_id)],
        };

        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&page_id) {
            page_dict.set("Contents", Object::Array(new_array));
        }
        Ok(())
    }

    fn embed_rgba_xobject(doc: &mut Document, rgba_path: &str) -> Result<ObjectId, String> {
        let data = std::fs::read(rgba_path)
            .map_err(|e| format!("Failed to read RGBA buffer: {e}"))?;
        if data.len() < 8 {
            return Err("Invalid RGBA buffer header.".into());
        }
        let w = u32::from_le_bytes([data[0], data[1], data[2], data[3]]);
        let h = u32::from_le_bytes([data[4], data[5], data[6], data[7]]);
        let pixel_count = (w as usize).saturating_mul(h as usize);
        if w == 0 || h == 0 || data.len() < 8 + pixel_count * 4 {
            return Err("Invalid RGBA dimensions or truncated buffer.".into());
        }
        let mut rgb = Vec::with_capacity(pixel_count * 3);
        let mut alpha = Vec::with_capacity(pixel_count);
        for px in data[8..8 + pixel_count * 4].chunks_exact(4) {
            rgb.push(px[0]);
            rgb.push(px[1]);
            rgb.push(px[2]);
            alpha.push(px[3]);
        }

        let mut smask_stream = Stream::new(
            dictionary! {
                "Type" => "XObject",
                "Subtype" => "Image",
                "Width" => w as i64,
                "Height" => h as i64,
                "ColorSpace" => "DeviceGray",
                "BitsPerComponent" => 8,
            },
            alpha,
        );
        let _ = smask_stream.compress();
        let smask_id = doc.add_object(smask_stream);

        let mut img_stream = Stream::new(
            dictionary! {
                "Type" => "XObject",
                "Subtype" => "Image",
                "Width" => w as i64,
                "Height" => h as i64,
                "ColorSpace" => "DeviceRGB",
                "BitsPerComponent" => 8,
                "SMask" => Object::Reference(smask_id),
            },
            rgb,
        );
        let _ = img_stream.compress();
        Ok(doc.add_object(img_stream))
    }

    fn embed_jpeg_xobject(
        doc: &mut Document,
        jpeg_path: &str,
        width_px: u32,
        height_px: u32,
    ) -> Result<ObjectId, String> {
        let bytes = std::fs::read(jpeg_path)
            .map_err(|e| format!("Failed to read flattened JPEG page: {e}"))?;
        if bytes.len() < 4 || bytes[0] != 0xFF || bytes[1] != 0xD8 {
            return Err("Flattened page file is not a valid JPEG.".into());
        }
        if width_px == 0 || height_px == 0 {
            return Err("Invalid flattened page dimensions.".into());
        }
        let img_dict = dictionary! {
            "Type" => "XObject",
            "Subtype" => "Image",
            "Width" => width_px as i64,
            "Height" => height_px as i64,
            "ColorSpace" => "DeviceRGB",
            "BitsPerComponent" => 8,
            "Filter" => "DCTDecode",
            "Length" => bytes.len() as i64,
        };
        // Do NOT call .compress() — payload is already JPEG (/DCTDecode).
        Ok(doc.add_object(Stream::new(img_dict, bytes)))
    }

    // ------------------------------------------------------------------------
    // VECTOR DRAWING HELPERS (Fill & Sign)
    // ------------------------------------------------------------------------

    fn emit_smooth_signature(
        ops: &mut String,
        strokes: &[Value],
        px: f32,
        py: f32,
        pw: f32,
        ph: f32,
        cr: f32,
        cg: f32,
        cb: f32,
        stroke_w: f32,
    ) {
        ops.push_str(&format!(
            "q\n{:.3} {:.3} {:.3} RG {:.2} w 1 J 1 j\n",
            cr, cg, cb, stroke_w.clamp(0.5, 14.0)
        ));
        for stroke in strokes {
            let Some(pts_val) = stroke.as_array() else { continue };
            let mut pts: Vec<(f32, f32)> = Vec::with_capacity(pts_val.len());
            for p in pts_val {
                if let Some(pair) = p.as_array() {
                    if pair.len() >= 2 {
                        let sx = pair[0].as_f64().unwrap_or(0.0).clamp(0.0, 1.0) as f32;
                        let sy = pair[1].as_f64().unwrap_or(0.0).clamp(0.0, 1.0) as f32;
                        // Map top-left normalized (sx, sy) into bottom-left visual PDF space.
                        pts.push((px + sx * pw, py + (1.0 - sy) * ph));
                    }
                }
            }
            if pts.is_empty() {
                continue;
            }
            if pts.len() == 1 {
                let (x, y) = pts[0];
                ops.push_str(&format!("{:.3} {:.3} m {:.3} {:.3} l S\n", x, y, x + 0.1, y));
                continue;
            }
            if pts.len() == 2 {
                ops.push_str(&format!(
                    "{:.3} {:.3} m {:.3} {:.3} l S\n",
                    pts[0].0, pts[0].1, pts[1].0, pts[1].1
                ));
                continue;
            }
            // Convert quadratic Bezier midpoint spline to exact cubic PDF Beziers (`c`).
            let mut cur = pts[0];
            ops.push_str(&format!("{:.3} {:.3} m\n", cur.0, cur.1));
            for i in 1..(pts.len() - 1) {
                let q = pts[i];
                let end = if i == pts.len() - 2 {
                    pts[i + 1]
                } else {
                    ((q.0 + pts[i + 1].0) * 0.5, (q.1 + pts[i + 1].1) * 0.5)
                };
                let c1 = (cur.0 + (2.0 / 3.0) * (q.0 - cur.0), cur.1 + (2.0 / 3.0) * (q.1 - cur.1));
                let c2 = (end.0 + (2.0 / 3.0) * (q.0 - end.0), end.1 + (2.0 / 3.0) * (q.1 - end.1));
                ops.push_str(&format!(
                    "{:.3} {:.3} {:.3} {:.3} {:.3} {:.3} c\n",
                    c1.0, c1.1, c2.0, c2.1, end.0, end.1
                ));
                cur = end;
            }
            ops.push_str("S\n");
        }
        ops.push_str("Q\n");
    }

    fn emit_circle_path(ops: &mut String, cx: f32, cy: f32, r: f32) {
        let k = 0.55228475 * r;
        ops.push_str(&format!(
            "{:.3} {:.3} m\n{:.3} {:.3} {:.3} {:.3} {:.3} {:.3} c\n{:.3} {:.3} {:.3} {:.3} {:.3} {:.3} c\n{:.3} {:.3} {:.3} {:.3} {:.3} {:.3} c\n{:.3} {:.3} {:.3} {:.3} {:.3} {:.3} c\n",
            cx + r, cy,
            cx + r, cy + k, cx + k, cy + r, cx, cy + r,
            cx - k, cy + r, cx - r, cy + k, cx - r, cy,
            cx - r, cy - k, cx - k, cy - r, cx, cy - r,
            cx + k, cy - r, cx + r, cy - k, cx + r, cy,
        ));
    }

    fn emit_mark(
        ops: &mut String,
        kind: &str,
        px: f32,
        py: f32,
        pw: f32,
        ph: f32,
        cr: f32,
        cg: f32,
        cb: f32,
        stroke_w: f32,
    ) {
        let sw = stroke_w.clamp(0.8, 10.0);
        let cx = px + pw * 0.5;
        let cy = py + ph * 0.5;
        let r = pw.min(ph) * 0.40;
        match kind {
            "cross" => {
                ops.push_str(&format!(
                    "q\n{:.3} {:.3} {:.3} RG {:.2} w 1 J 1 j\n{:.3} {:.3} m {:.3} {:.3} l S\n{:.3} {:.3} m {:.3} {:.3} l S\nQ\n",
                    cr, cg, cb, sw,
                    px + pw * 0.16, py + ph * 0.16, px + pw * 0.84, py + ph * 0.84,
                    px + pw * 0.16, py + ph * 0.84, px + pw * 0.84, py + ph * 0.16,
                ));
            }
            "dot" => {
                ops.push_str(&format!("q\n{:.3} {:.3} {:.3} rg\n", cr, cg, cb));
                emit_circle_path(ops, cx, cy, pw.min(ph) * 0.30);
                ops.push_str("f\nQ\n");
            }
            "circle" => {
                ops.push_str(&format!("q\n{:.3} {:.3} {:.3} RG {:.2} w\n", cr, cg, cb, sw));
                emit_circle_path(ops, cx, cy, r);
                ops.push_str("S\nQ\n");
            }
            _ => {
                // Default: crisp checkmark
                ops.push_str(&format!(
                    "q\n{:.3} {:.3} {:.3} RG {:.2} w 1 J 1 j\n{:.3} {:.3} m {:.3} {:.3} l {:.3} {:.3} l S\nQ\n",
                    cr, cg, cb, sw,
                    px + pw * 0.12, py + ph * 0.48,
                    px + pw * 0.38, py + ph * 0.18,
                    px + pw * 0.88, py + ph * 0.82,
                ));
            }
        }
    }

    // ---- 1. APPLY FILL & SIGN ----
    pub fn apply_fill_and_sign(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;
        strip_encrypt_trailer(&mut doc);

        let items = opts
            .get("items")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();
        if items.is_empty() {
            return Err(json!({ "ok": false, "error": "Add at least one signature, text, date, or mark before saving." }));
        }

        let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
        if page_ids.is_empty() {
            return Err(json!({ "ok": false, "error": "PDF has no pages." }));
        }

        let mut by_page: BTreeMap<usize, Vec<&Value>> = BTreeMap::new();
        for item in &items {
            let p_idx = item.get("pageIndex").and_then(Value::as_u64).unwrap_or(0) as usize;
            if p_idx < page_ids.len() {
                by_page.entry(p_idx).or_default().push(item);
            }
        }

        let mut img_counter = 0usize;
        let mut stamped_count = 0usize;
        let touched_pages = by_page.len();

        for (p_idx, page_items) in by_page {
            let pid = page_ids[p_idx];
            let bbox = resolve_page_box(&doc, pid);
            let rot = resolve_page_rotate(&doc, pid);
            let (vw, vh, base_cm) = visual_to_page_cm(bbox, rot);

            let mut added_regular_font = false;
            let mut added_bold_font = false;
            let mut ops = String::new();
            ops.push_str("q\n");
            ops.push_str(&base_cm);

            for item in page_items {
                let kind = item.get("type").and_then(Value::as_str).unwrap_or("");
                let nx = item.get("x").and_then(Value::as_f64).unwrap_or(0.1).clamp(0.0, 0.99) as f32;
                let ny = item.get("y").and_then(Value::as_f64).unwrap_or(0.1).clamp(0.0, 0.99) as f32;
                let nw = item.get("w").and_then(Value::as_f64).unwrap_or(0.2).clamp(0.005, 1.0) as f32;
                let nh = item.get("h").and_then(Value::as_f64).unwrap_or(0.05).clamp(0.005, 1.0) as f32;

                let px = nx * vw;
                let pw = nw * vw;
                let ph = nh * vh;
                let py = vh - (ny + nh) * vh;

                let color_hex = item.get("colorHex").and_then(Value::as_str).unwrap_or("#111827");
                let (cr, cg, cb) = parse_hex_color(color_hex, (0.067, 0.094, 0.153));
                let stroke_w = item.get("strokeWidthPt").and_then(Value::as_f64).unwrap_or(2.0) as f32;

                match kind {
                    "signature" => {
                        if let Some(strokes) = item.get("strokes").and_then(Value::as_array) {
                            emit_smooth_signature(&mut ops, strokes, px, py, pw, ph, cr, cg, cb, stroke_w);
                            stamped_count += 1;
                        }
                    }
                    "mark" => {
                        let mark_kind = item.get("markKind").and_then(Value::as_str).unwrap_or("check");
                        emit_mark(&mut ops, mark_kind, px, py, pw, ph, cr, cg, cb, stroke_w);
                        stamped_count += 1;
                    }
                    "text" => {
                        let text = item.get("text").and_then(Value::as_str).unwrap_or("");
                        if text.is_empty() {
                            continue;
                        }
                        let bold = item.get("bold").and_then(Value::as_bool).unwrap_or(false);
                        let font_key = if bold {
                            if !added_bold_font {
                                add_font_to_page(&mut doc, pid, "LPFSFB", "Helvetica-Bold");
                                added_bold_font = true;
                            }
                            "LPFSFB"
                        } else {
                            if !added_regular_font {
                                add_font_to_page(&mut doc, pid, "LPFSFR", "Helvetica");
                                added_regular_font = true;
                            }
                            "LPFSFR"
                        };
                        let fs = item
                            .get("fontSizePt")
                            .and_then(Value::as_f64)
                            .map(|v| v as f32)
                            .unwrap_or_else(|| (ph * 0.72).clamp(6.0, 96.0))
                            .clamp(5.0, 120.0);
                        let baseline_y = py + (ph - fs) * 0.5 + fs * 0.16;
                        ops.push_str(&format!(
                            "q\n{:.3} {:.3} {:.3} rg\nBT /{} {:.2} Tf {:.3} {:.3} Td ({}) Tj ET\nQ\n",
                            cr, cg, cb, font_key, fs, px + 1.0, baseline_y, pdf_escape(text)
                        ));
                        stamped_count += 1;
                    }
                    "image" => {
                        let rgba_path = item.get("rgbaPath").and_then(Value::as_str).unwrap_or("");
                        if rgba_path.is_empty() {
                            continue;
                        }
                        let img_id = embed_rgba_xobject(&mut doc, rgba_path)
                            .map_err(|e| json!({ "ok": false, "error": e }))?;
                        let xkey = format!("LPFSIMG{img_counter}");
                        img_counter += 1;
                        add_xobject_to_page(&mut doc, pid, &xkey, img_id);
                        ops.push_str(&format!(
                            "q\n{:.3} 0 0 {:.3} {:.3} {:.3} cm\n/{} Do\nQ\n",
                            pw, ph, px, py, xkey
                        ));
                        stamped_count += 1;
                    }
                    _ => {}
                }
            }

            ops.push_str("Q\n");
            append_overlay_stream(&mut doc, pid, ops.into_bytes(), "FillAndSign")
                .map_err(|e| json!({ "ok": false, "error": e }))?;
        }

        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;
        Ok(json!({
            "ok": true,
            "stampedCount": stamped_count,
            "touchedPages": touched_pages,
        }))
    }

    // ------------------------------------------------------------------------
    // TRUE REDACT HELPERS (Form/Link Scrubbing + BFS Reachability GC)
    // ------------------------------------------------------------------------

    fn collect_annot_ids(doc: &Document, page_id: ObjectId) -> Vec<ObjectId> {
        let mut ids = Vec::new();
        let Ok(annots_obj) = doc.get_dictionary(page_id).and_then(|d| d.get(b"Annots")) else {
            return ids;
        };
        let arr = match annots_obj {
            Object::Array(a) => Some(a),
            Object::Reference(rid) => doc.objects.get(rid).and_then(|o| o.as_array().ok()),
            _ => None,
        };
        if let Some(list) = arr {
            for item in list {
                if let Object::Reference(aid) = item {
                    ids.push(*aid);
                }
            }
        }
        ids
    }

    fn is_field_on_redacted_page(
        doc: &Document,
        field_id: ObjectId,
        dropped_annots: &HashSet<ObjectId>,
        redacted_pages: &HashSet<ObjectId>,
    ) -> bool {
        if dropped_annots.contains(&field_id) {
            return true;
        }
        if let Ok(dict) = doc.get_dictionary(field_id) {
            if let Ok(Object::Reference(p_ref)) = dict.get(b"P") {
                if redacted_pages.contains(p_ref) {
                    return true;
                }
            }
        }
        false
    }

    fn prune_field_node(
        doc: &Document,
        field_id: ObjectId,
        dropped_annots: &HashSet<ObjectId>,
        redacted_pages: &HashSet<ObjectId>,
        updates: &mut Vec<(ObjectId, Vec<Object>)>,
        depth: usize,
    ) -> (bool, usize) {
        if depth > 16 {
            return (true, 0);
        }
        if is_field_on_redacted_page(doc, field_id, dropped_annots, redacted_pages) {
            return (false, 1);
        }
        let Ok(dict) = doc.get_dictionary(field_id) else {
            return (true, 0);
        };
        let kids_arr = match dict.get(b"Kids") {
            Ok(Object::Array(a)) => Some(a),
            Ok(Object::Reference(rid)) => doc.objects.get(rid).and_then(|o| o.as_array().ok()),
            _ => None,
        };
        let Some(kids) = kids_arr else {
            return (true, 0);
        };

        let mut kept_kids = Vec::with_capacity(kids.len());
        let mut removed = 0usize;
        for kid in kids {
            match kid {
                Object::Reference(kid_id) => {
                    let (keep, r) = prune_field_node(
                        doc,
                        *kid_id,
                        dropped_annots,
                        redacted_pages,
                        updates,
                        depth + 1,
                    );
                    removed += r;
                    if keep {
                        kept_kids.push(kid.clone());
                    }
                }
                other => kept_kids.push(other.clone()),
            }
        }
        if removed > 0 {
            if kept_kids.is_empty() {
                // Entire parent field only belonged to redacted pages — drop it and its /V value.
                return (false, removed + 1);
            }
            updates.push((field_id, kept_kids));
        }
        (true, removed)
    }

    fn scrub_acroform_for_redacted_pages(
        doc: &mut Document,
        root_id: ObjectId,
        dropped_annots: &HashSet<ObjectId>,
        redacted_pages: &HashSet<ObjectId>,
    ) -> usize {
        let acro_ref = doc
            .get_dictionary(root_id)
            .ok()
            .and_then(|d| d.get(b"AcroForm").ok().cloned());
        let acro_id = match acro_ref {
            Some(Object::Reference(id)) => Some(id),
            _ => None,
        };
        let acro_dict_opt = match &acro_ref {
            Some(Object::Dictionary(d)) => Some(d.clone()),
            Some(Object::Reference(id)) => doc.get_dictionary(*id).ok().cloned(),
            _ => None,
        };
        let Some(mut acro_dict) = acro_dict_opt else {
            return 0;
        };

        // Remove XFA XML packets which can hold duplicate unredacted form data.
        acro_dict.remove(b"XFA");

        let fields_arr = match acro_dict.get(b"Fields") {
            Ok(Object::Array(a)) => Some(a.clone()),
            Ok(Object::Reference(rid)) => doc.objects.get(rid).and_then(|o| o.as_array().ok()).cloned(),
            _ => None,
        };

        let mut updates: Vec<(ObjectId, Vec<Object>)> = Vec::new();
        let mut total_removed = 0usize;
        let mut kept_top_fields = Vec::new();

        if let Some(fields) = fields_arr {
            for item in fields {
                match item {
                    Object::Reference(fid) => {
                        let (keep, r) = prune_field_node(
                            doc,
                            fid,
                            dropped_annots,
                            redacted_pages,
                            &mut updates,
                            0,
                        );
                        total_removed += r;
                        if keep {
                            kept_top_fields.push(item);
                        }
                    }
                    other => kept_top_fields.push(other),
                }
            }
        }

        for (fid, new_kids) in updates {
            if let Some(Object::Dictionary(fd)) = doc.objects.get_mut(&fid) {
                fd.set("Kids", Object::Array(new_kids));
            }
        }

        if kept_top_fields.is_empty() && total_removed > 0 {
            if let Some(Object::Dictionary(root_dict)) = doc.objects.get_mut(&root_id) {
                root_dict.remove(b"AcroForm");
            }
        } else {
            acro_dict.set("Fields", Object::Array(kept_top_fields));
            if let Some(id) = acro_id {
                doc.objects.insert(id, Object::Dictionary(acro_dict));
            } else if let Some(Object::Dictionary(root_dict)) = doc.objects.get_mut(&root_id) {
                root_dict.set("AcroForm", Object::Dictionary(acro_dict));
            }
        }

        total_removed
    }

    fn collect_refs_in_object(obj: &Object, queue: &mut VecDeque<ObjectId>, seen: &mut HashSet<ObjectId>) {
        match obj {
            Object::Reference(id) => {
                if seen.insert(*id) {
                    queue.push_back(*id);
                }
            }
            Object::Array(arr) => {
                for item in arr {
                    collect_refs_in_object(item, queue, seen);
                }
            }
            Object::Dictionary(dict) => {
                for (_, v) in dict.iter() {
                    collect_refs_in_object(v, queue, seen);
                }
            }
            Object::Stream(st) => {
                for (_, v) in st.dict.iter() {
                    collect_refs_in_object(v, queue, seen);
                }
            }
            _ => {}
        }
    }

    fn gc_unreachable_objects(doc: &mut Document) -> usize {
        let mut seen: HashSet<ObjectId> = HashSet::new();
        let mut queue: VecDeque<ObjectId> = VecDeque::new();

        for (_, val) in doc.trailer.iter() {
            collect_refs_in_object(val, &mut queue, &mut seen);
        }

        while let Some(id) = queue.pop_front() {
            if let Some(obj) = doc.objects.get(&id) {
                collect_refs_in_object(obj, &mut queue, &mut seen);
            }
        }

        let before = doc.objects.len();
        doc.objects.retain(|id, _| seen.contains(id));
        before.saturating_sub(doc.objects.len())
    }

    fn replace_trailer_id(doc: &mut Document, seed_path: &str) {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0xCAFE_BABE);
        let mut h: u64 = 0xcbf29ce484222325 ^ (nanos as u64);
        for b in seed_path.as_bytes() {
            h ^= *b as u64;
            h = h.wrapping_mul(0x100000001b3);
        }
        let mut id = Vec::with_capacity(16);
        id.extend_from_slice(&h.to_le_bytes());
        id.extend_from_slice(&(h.rotate_left(23) ^ (nanos >> 64) as u64).to_le_bytes());
        doc.trailer.set(
            "ID",
            Object::Array(vec![
                Object::String(id.clone(), StringFormat::Hexadecimal),
                Object::String(id, StringFormat::Hexadecimal),
            ]),
        );
    }

    // ---- 2. APPLY TRUE REDACTIONS ----
    pub fn apply_true_redactions(input_path: &str, output_path: &str, opts: &Value) -> Result<Value, Value> {
        let password = opts.get("password").and_then(Value::as_str).unwrap_or("");
        let scrub_metadata = opts.get("scrubMetadata").and_then(Value::as_bool).unwrap_or(true);
        let scrub_bookmarks = opts.get("scrubBookmarks").and_then(Value::as_bool).unwrap_or(true);
        let scrub_all_links = opts.get("scrubAllLinks").and_then(Value::as_bool).unwrap_or(false);

        let mut doc = load_doc(input_path, password).map_err(|(wrong_pw, msg)| {
            json!({ "ok": false, "wrongPassword": wrong_pw, "error": msg })
        })?;
        strip_encrypt_trailer(&mut doc);

        let page_ids: Vec<ObjectId> = doc.get_pages().values().copied().collect();
        if page_ids.is_empty() {
            return Err(json!({ "ok": false, "error": "PDF has no pages." }));
        }

        let flattened_pages = opts
            .get("flattenedPages")
            .and_then(Value::as_array)
            .cloned()
            .unwrap_or_default();

        let mut redacted_page_ids: HashSet<ObjectId> = HashSet::new();
        let mut dropped_annot_ids: HashSet<ObjectId> = HashSet::new();
        let mut removed_annots = 0usize;

        for entry in &flattened_pages {
            let p_idx = entry.get("pageIndex").and_then(Value::as_u64).unwrap_or(u64::MAX) as usize;
            let Some(&pid) = page_ids.get(p_idx) else { continue };
            let jpeg_path = entry.get("jpegPath").and_then(Value::as_str).unwrap_or("");
            let w_px = entry.get("widthPx").and_then(Value::as_u64).unwrap_or(0) as u32;
            let h_px = entry.get("heightPx").and_then(Value::as_u64).unwrap_or(0) as u32;

            let bbox = resolve_page_box(&doc, pid);
            let rot = resolve_page_rotate(&doc, pid);
            let (vw, vh, _) = visual_to_page_cm(bbox, rot);

            // Track annotations on this redacted page so /AcroForm widgets are also wiped.
            let annots = collect_annot_ids(&doc, pid);
            removed_annots += annots.len();
            for aid in annots {
                dropped_annot_ids.insert(aid);
            }
            redacted_page_ids.insert(pid);

            let img_id = embed_jpeg_xobject(&mut doc, jpeg_path, w_px, h_px)
                .map_err(|e| json!({ "ok": false, "error": e }))?;

            let content_ops = format!("q\n{:.3} 0 0 {:.3} 0 0 cm\n/LPREDIMG Do\nQ\n", vw, vh);
            let mut content_stream = Stream::new(dictionary! {}, content_ops.into_bytes());
            let _ = content_stream.compress();
            let content_id = doc.add_object(content_stream);

            let new_resources = dictionary! {
                "XObject" => dictionary! {
                    "LPREDIMG" => Object::Reference(img_id),
                }
            };

            if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&pid) {
                page_dict.set(
                    "MediaBox",
                    vec![
                        0.into(),
                        0.into(),
                        Object::Real(vw as f64),
                        Object::Real(vh as f64),
                    ],
                );
                page_dict.remove(b"CropBox");
                page_dict.remove(b"TrimBox");
                page_dict.remove(b"BleedBox");
                page_dict.remove(b"ArtBox");
                page_dict.set("Rotate", 0);
                page_dict.set("Resources", Object::Dictionary(new_resources));
                page_dict.set("Contents", Object::Reference(content_id));
                page_dict.remove(b"Annots");
                page_dict.remove(b"AA");
                page_dict.remove(b"Metadata");
                page_dict.remove(b"PieceInfo");
                page_dict.remove(b"Tabs");
                page_dict.remove(b"StructParents");
                page_dict.remove(b"Group");
                page_dict.remove(b"VP");
            }
        }

        // Optional: strip /Link annotations on non-redacted pages too.
        if scrub_all_links {
            for &pid in &page_ids {
                if redacted_page_ids.contains(&pid) {
                    continue;
                }
                let annots_obj = doc
                    .get_dictionary(pid)
                    .ok()
                    .and_then(|d| d.get(b"Annots").ok().cloned());
                let arr = match annots_obj {
                    Some(Object::Array(a)) => Some(a),
                    Some(Object::Reference(rid)) => {
                        doc.objects.get(&rid).and_then(|o| o.as_array().ok()).cloned()
                    }
                    _ => None,
                };
                if let Some(list) = arr {
                    let orig_len = list.len();
                    let kept: Vec<Object> = list
                        .into_iter()
                        .filter(|item| {
                            let dict = match item {
                                Object::Reference(id) => doc.get_dictionary(*id).ok(),
                                Object::Dictionary(d) => Some(d),
                                _ => None,
                            };
                            let is_link = dict
                                .and_then(|d| d.get(b"Subtype").ok())
                                .and_then(obj_as_bytes)
                                == Some(b"Link");
                            !is_link
                        })
                        .collect();
                    if kept.len() < orig_len {
                        removed_annots += orig_len - kept.len();
                        if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&pid) {
                            if kept.is_empty() {
                                page_dict.remove(b"Annots");
                            } else {
                                page_dict.set("Annots", Object::Array(kept));
                            }
                        }
                    }
                }
            }
        }

        let root_id = match doc.trailer.get(b"Root").cloned() {
            Ok(Object::Reference(id)) => Some(id),
            _ => None,
        };

        let mut removed_form_fields = 0usize;
        if let Some(rid) = root_id {
            if !redacted_page_ids.is_empty() {
                removed_form_fields =
                    scrub_acroform_for_redacted_pages(&mut doc, rid, &dropped_annot_ids, &redacted_page_ids);
            }

            if let Some(Object::Dictionary(root_dict)) = doc.objects.get_mut(&rid) {
                if !redacted_page_ids.is_empty() || scrub_metadata {
                    // Accessibility tag trees can hold duplicate /ActualText of redacted content.
                    root_dict.remove(b"StructTreeRoot");
                    root_dict.remove(b"MarkInfo");
                }
                if scrub_metadata {
                    root_dict.remove(b"Metadata");
                    root_dict.remove(b"PieceInfo");
                    root_dict.remove(b"Threads");
                    root_dict.remove(b"SpiderInfo");
                    root_dict.remove(b"Legal");
                    root_dict.remove(b"OpenAction");
                    root_dict.remove(b"AA");
                    root_dict.remove(b"Collection");
                    if scrub_bookmarks {
                        root_dict.remove(b"Outlines");
                    }
                    if !redacted_page_ids.is_empty() {
                        root_dict.remove(b"Names");
                    }
                }
            }
        }

        if scrub_metadata {
            doc.trailer.remove(b"Info");
            replace_trailer_id(&mut doc, output_path);
            for &pid in &page_ids {
                if !redacted_page_ids.contains(&pid) {
                    if let Some(Object::Dictionary(page_dict)) = doc.objects.get_mut(&pid) {
                        page_dict.remove(b"PieceInfo");
                        page_dict.remove(b"Metadata");
                    }
                }
            }
        }

        // Permanently delete all orphaned text/font/image/annot/XMP/Info objects from doc.objects.
        let removed_objects = gc_unreachable_objects(&mut doc);

        save_doc(&mut doc, output_path).map_err(|e| json!({ "ok": false, "error": e }))?;

        Ok(json!({
            "ok": true,
            "redactedPages": redacted_page_ids.len(),
            "removedAnnots": removed_annots,
            "removedFormFields": removed_form_fields,
            "removedObjects": removed_objects,
            "metadataScrubbed": scrub_metadata,
        }))
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeApplyFillAndSign(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase2::read_jstr(&mut env, &input_path)
            .map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase2::read_jstr(&mut env, &output_path)
            .map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase2::read_jstr(&mut env, &options_json)
            .map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| {
            pdf_toolkit_phase2::apply_fill_and_sign(&inp, &out, &opts)
        }))
        .map_err(|_| json!({ "ok": false, "error": "native panic applying Fill & Sign" }))?
    })();
    let payload = match res {
        Ok(v) | Err(v) => v.to_string(),
    };
    pdf_toolkit_phase2::to_jstr(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_PdfNativeBridge_nativeApplyTrueRedactions(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    options_json: JString,
) -> jstring {
    let res: Result<Value, Value> = (|| {
        let inp = pdf_toolkit_phase2::read_jstr(&mut env, &input_path)
            .map_err(|e| json!({ "ok": false, "error": e }))?;
        let out = pdf_toolkit_phase2::read_jstr(&mut env, &output_path)
            .map_err(|e| json!({ "ok": false, "error": e }))?;
        let raw_opts = pdf_toolkit_phase2::read_jstr(&mut env, &options_json)
            .map_err(|e| json!({ "ok": false, "error": e }))?;
        let opts: Value = serde_json::from_str(&raw_opts).unwrap_or_else(|_| json!({}));
        std::panic::catch_unwind(AssertUnwindSafe(|| {
            pdf_toolkit_phase2::apply_true_redactions(&inp, &out, &opts)
        }))
        .map_err(|_| json!({ "ok": false, "error": "native panic applying True Redact" }))?
    })();
    let payload = match res {
        Ok(v) | Err(v) => v.to_string(),
    };
    pdf_toolkit_phase2::to_jstr(&mut env, &payload)
}
