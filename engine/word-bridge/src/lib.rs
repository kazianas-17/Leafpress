use calamine::{Data, Reader, open_workbook_auto};
use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use lopdf::{Dictionary, Document, Object, ObjectId};
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap};
use std::panic::AssertUnwindSafe;
use std::path::Path;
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
    if !font_dir.is_empty() {
        INIT_FONTS.call_once(|| {
            // SAFETY: Invoked once before WordCraft initializes font paths.
            unsafe {
                std::env::set_var("CRAFT_FONTS_DIR", font_dir);
            }
        });
    }

    let doc = wordcraft_engine::io::open_path(Path::new(input_path))
        .map_err(|e| format!("open_path failed: {e}"))?;

    wordcraft_engine::io::save_path(Path::new(output_path), &doc)
        .map_err(|e| format!("save_path failed: {e}"))?;

    Ok(())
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

        std::panic::catch_unwind(AssertUnwindSafe(|| compress_pdf(&input, &output)))
            .map_err(|_| "native panic compressing PDF".to_string())?
    })();

    let message = result.err().unwrap_or_default();
    to_jstring(&mut env, &message)
}

// ============================================================================
// 5. SPREADSHEET READER (.xlsx, .xls, .xlsb, .ods via calamine)
// ============================================================================

fn format_cell(cell: &Data) -> String {
    match cell {
        Data::Empty => String::new(),
        Data::String(s) => s.clone(),
        Data::Int(i) => i.to_string(),
        Data::Float(f) => {
            if f.fract() == 0.0 && f.abs() < 1e15 {
                format!("{:.0}", f)
            } else {
                f.to_string()
            }
        }
        Data::Bool(b) => if *b { "TRUE" } else { "FALSE" }.to_string(),
        other => other.to_string(),
    }
}

fn read_spreadsheet(input_path: &str, max_rows: usize) -> Result<Value, String> {
    let mut workbook = open_workbook_auto(input_path)
        .map_err(|e| format!("failed to open spreadsheet: {e}"))?;

    let sheet_names = workbook.sheet_names();
    let mut sheets_out: Vec<Value> = Vec::with_capacity(sheet_names.len());
    let row_cap = if max_rows == 0 { 5000 } else { max_rows };

    for name in sheet_names {
        let range = match workbook.worksheet_range(&name) {
            Ok(r) => r,
            Err(_) => continue,
        };

        let total_rows = range.height();
        let total_cols = range.width();
        let truncated = total_rows > row_cap;

        let mut rows_out: Vec<Vec<String>> = Vec::new();
        for row in range.rows().take(row_cap) {
            let formatted: Vec<String> = row.iter().map(format_cell).collect();
            rows_out.push(formatted);
        }

        // Trim completely empty trailing rows
        while rows_out
            .last()
            .is_some_and(|r| r.iter().all(|c| c.is_empty()))
        {
            rows_out.pop();
        }

        sheets_out.push(json!({
            "name": name,
            "rowCount": total_rows,
            "colCount": total_cols,
            "truncated": truncated,
            "rows": rows_out,
        }));
    }

    Ok(json!({ "ok": true, "sheets": sheets_out }))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_SpreadsheetNativeBridge_nativeReadSpreadsheet(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    max_rows_per_sheet: jint,
) -> jstring {
    let result: Result<Value, String> = (|| {
        let path = read_jstring(&mut env, &input_path)?;
        let cap = max_rows_per_sheet.max(0) as usize;

        std::panic::catch_unwind(AssertUnwindSafe(|| read_spreadsheet(&path, cap)))
            .map_err(|_| "native panic reading spreadsheet".to_string())?
    })();

    let payload = match result {
        Ok(val) => val.to_string(),
        Err(err) => json!({ "ok": false, "error": err, "sheets": [] }).to_string(),
    };
    to_jstring(&mut env, &payload)
}
