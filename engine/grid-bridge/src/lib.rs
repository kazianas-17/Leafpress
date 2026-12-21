use gridcraft_core::Value as CellValue;
use gridcraft_model::Workbook;
use gridcraft_model::features::LineInfo;
use gridcraft_model::sheet::Visibility;
use gridcraft_model::style::{HAlign, PatternType, StyleId, Theme, VAlign};
use gridcraft_numfmt::{NumberFormat, format_value};
use gridcraft_xlsx::{CsvOptions, Format};
use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::panic::AssertUnwindSafe;
use std::path::Path;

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

fn load_workbook(input_path: &str) -> Result<Workbook, String> {
    let bytes = std::fs::read(input_path)
        .map_err(|e| format!("failed to read spreadsheet: {e}"))?;

    match gridcraft_xlsx::sniff(&bytes) {
        Format::Xlsx => gridcraft_xlsx::read_xlsx(&bytes)
            .map(|(wb, _)| wb)
            .map_err(|e| format!("XLSX read failed: {e:?}")),
        Format::Xls => gridcraft_xlsx::read_xls(&bytes)
            .map(|(wb, _)| wb)
            .map_err(|e| format!("XLS read failed: {e:?}")),
        Format::Xlsb => gridcraft_xlsx::read_xlsb(&bytes)
            .map(|(wb, _)| wb)
            .map_err(|e| format!("XLSB read failed: {e:?}")),
        Format::Ods => gridcraft_xlsx::read_ods(&bytes)
            .map(|(wb, _)| wb)
            .map_err(|e| format!("ODS read failed: {e:?}")),
        Format::Csv => gridcraft_xlsx::read_csv(&bytes, &CsvOptions::default())
            .map_err(|e| format!("CSV read failed: {e:?}")),
        Format::Encrypted => Err("This spreadsheet is password-protected.".into()),
        Format::LegacyBinary | Format::Unknown => {
            let lower = input_path.to_ascii_lowercase();
            if lower.ends_with(".csv") || lower.ends_with(".tsv") {
                gridcraft_xlsx::read_csv(&bytes, &CsvOptions::default())
                    .map_err(|e| format!("CSV read failed: {e:?}"))
            } else {
                gridcraft_xlsx::read_xlsx(&bytes)
                    .map(|(wb, _)| wb)
                    .map_err(|e| format!("Unsupported spreadsheet format: {e:?}"))
            }
        }
    }
}

fn halign_code(h: HAlign) -> &'static str {
    match h {
        HAlign::General => "g",
        HAlign::Left => "l",
        HAlign::Center | HAlign::CenterAcross => "c",
        HAlign::Right => "r",
        HAlign::Justify | HAlign::Distributed => "j",
        HAlign::Fill => "l",
    }
}

fn valign_code(v: VAlign) -> &'static str {
    match v {
        VAlign::Top => "t",
        VAlign::Center => "c",
        VAlign::Bottom | VAlign::Justify | VAlign::Distributed => "b",
    }
}

fn serialize_border(line: &gridcraft_model::style::BorderLine, theme: &Theme) -> Option<Value> {
    if line.is_none() {
        return None;
    }
    let w = line.style.width().max(0.5);
    let col = line.color.hex(theme).unwrap_or_else(|| "#555555".to_string());
    Some(json!([w, col]))
}

fn serialize_style(wb: &Workbook, style_id: StyleId) -> Value {
    let st = wb.styles.get(style_id);
    let bg = if st.fill.pattern == PatternType::Solid {
        st.fill.fg.hex(&wb.theme)
    } else {
        None
    };
    let fg = st.font.color.hex(&wb.theme);
    let underline = format!("{:?}", st.font.underline) != "None";

    let mut obj = serde_json::Map::new();
    obj.insert("sz".into(), json!(st.font.size.clamp(6.0, 72.0)));
    if st.font.bold {
        obj.insert("b".into(), json!(true));
    }
    if st.font.italic {
        obj.insert("i".into(), json!(true));
    }
    if st.font.strike {
        obj.insert("st".into(), json!(true));
    }
    if underline {
        obj.insert("u".into(), json!(true));
    }
    if let Some(c) = fg {
        obj.insert("fg".into(), json!(c));
    }
    if let Some(c) = bg {
        obj.insert("bg".into(), json!(c));
    }
    obj.insert("h".into(), json!(halign_code(st.align.h)));
    obj.insert("v".into(), json!(valign_code(st.align.v)));
    if st.align.wrap {
        obj.insert("wrap".into(), json!(true));
    }
    if let Some(b) = serialize_border(&st.borders.top, &wb.theme) {
        obj.insert("bt".into(), b);
    }
    if let Some(b) = serialize_border(&st.borders.bottom, &wb.theme) {
        obj.insert("bb".into(), b);
    }
    if let Some(b) = serialize_border(&st.borders.left, &wb.theme) {
        obj.insert("bl".into(), b);
    }
    if let Some(b) = serialize_border(&st.borders.right, &wb.theme) {
        obj.insert("br".into(), b);
    }
    Value::Object(obj)
}

fn ext_for_mime(mime: &str) -> &'static str {
    if mime.contains("jpeg") || mime.contains("jpg") {
        "jpg"
    } else if mime.contains("webp") {
        "webp"
    } else if mime.contains("gif") {
        "gif"
    } else {
        "png"
    }
}

fn read_workbook_json(
    input_path: &str,
    image_cache_dir: &str,
    max_rows: usize,
    max_cols: usize,
) -> Result<Value, String> {
    let wb = load_workbook(input_path)?;
    let row_cap = if max_rows == 0 { 5000 } else { max_rows } as u32;
    let col_cap = if max_cols == 0 { 200 } else { max_cols } as u32;

    let img_dir = if image_cache_dir.is_empty() {
        None
    } else {
        let p = Path::new(image_cache_dir);
        let _ = std::fs::create_dir_all(p);
        Some(p)
    };

    let any_visible = wb.sheets.iter().any(|s| s.visibility == Visibility::Visible);
    let mut sheets_out: Vec<Value> = Vec::with_capacity(wb.sheets.len());

    for (sheet_idx, sheet) in wb.sheets.iter().enumerate() {
        if any_visible && sheet.visibility != Visibility::Visible {
            continue;
        }

        let mut max_r: u32 = 0;
        let mut max_c: u32 = 0;
        let mut has_any = false;

        if let Some(used) = sheet.cells.used_range() {
            max_r = max_r.max(used.end.row);
            max_c = max_c.max(used.end.col);
            has_any = true;
        }
        for m in &sheet.merges {
            max_r = max_r.max(m.end.row);
            max_c = max_c.max(m.end.col);
            has_any = true;
        }
        for img in &sheet.images {
            max_r = max_r.max(img.anchor.cell.row.saturating_add(4));
            max_c = max_c.max(img.anchor.cell.col.saturating_add(2));
            has_any = true;
        }

        let total_rows = if has_any { max_r.saturating_add(1) } else { 0 };
        let total_cols = if has_any { max_c.saturating_add(1) } else { 0 };
        let truncated = total_rows > row_cap || total_cols > col_cap;
        let emit_rows = total_rows.min(row_cap);
        let emit_cols = total_cols.min(col_cap);

        let default_cw = sheet.default_col_width.max(36.0);
        let default_rh = sheet.default_row_height.max(18.0);

        let mut col_widths: Vec<f32> = Vec::with_capacity(emit_cols as usize);
        for c in 0..emit_cols {
            let w = match sheet.cols.get(&c) {
                Some(info) if info.hidden => 0.0,
                Some(LineInfo { size: Some(w), .. }) => w.max(0.0),
                _ => default_cw,
            };
            col_widths.push(w);
        }

        let mut row_heights: Vec<f32> = Vec::with_capacity(emit_rows as usize);
        let mut custom_rows: Vec<bool> = Vec::with_capacity(emit_rows as usize);
        for r in 0..emit_rows {
            let (h, is_custom) = match sheet.rows.get(&r) {
                Some(info) if info.hidden => (0.0, true),
                Some(LineInfo { size: Some(h), .. }) => (h.max(0.0), true),
                _ => (default_rh, false),
            };
            row_heights.push(h);
            custom_rows.push(is_custom);
        }

        let mut style_map: HashMap<u32, usize> = HashMap::new();
        let mut styles_out: Vec<Value> = Vec::new();
        let mut cells_out: Vec<Value> = Vec::new();

        for (cref, cell) in sheet.cells.iter() {
            if cref.row >= emit_rows || cref.col >= emit_cols {
                continue;
            }
            let is_empty = matches!(cell.value, CellValue::Empty);
            let hl = sheet.hyperlinks.get(&cref);
            if is_empty && cell.style.0 == 0 && hl.is_none() {
                continue;
            }

            let style_idx = *style_map.entry(cell.style.0).or_insert_with(|| {
                let idx = styles_out.len();
                styles_out.push(serialize_style(&wb, cell.style));
                idx
            });

            let (text, is_numeric, num_color) = if is_empty {
                (String::new(), false, None)
            } else {
                let nf_code = wb.styles.get(cell.style).num_fmt.as_str();
                let nf = NumberFormat::parse_cached(nf_code);
                let fmt = format_value(&cell.value, &nf, wb.date_system);
                let c_hex = fmt
                    .color
                    .and_then(|fc| fc.rgb())
                    .map(|[r, g, b]| format!("#{r:02X}{g:02X}{b:02X}"));
                (fmt.text, fmt.numeric, c_hex)
            };

            let mut cell_obj = serde_json::Map::new();
            cell_obj.insert("r".into(), json!(cref.row));
            cell_obj.insert("c".into(), json!(cref.col));
            cell_obj.insert("v".into(), json!(text));
            cell_obj.insert("s".into(), json!(style_idx));
            if is_numeric {
                cell_obj.insert("n".into(), json!(true));
            }
            if let Some(fg_override) = num_color {
                cell_obj.insert("fg".into(), json!(fg_override));
            }
            if let Some(link) = hl {
                cell_obj.insert("link".into(), json!(link.target));
                cell_obj.insert("linkExt".into(), json!(link.external));
            }
            cells_out.push(Value::Object(cell_obj));
        }

        let merges_out: Vec<Value> = sheet
            .merges
            .iter()
            .filter(|m| m.start.row < emit_rows && m.start.col < emit_cols)
            .map(|m| {
                json!([
                    m.start.row,
                    m.start.col,
                    m.end.row.min(emit_rows.saturating_sub(1)),
                    m.end.col.min(emit_cols.saturating_sub(1))
                ])
            })
            .collect();

        let mut images_out: Vec<Value> = Vec::new();
        if let Some(dir) = img_dir {
            for (img_idx, img) in sheet.images.iter().enumerate() {
                if img.anchor.cell.row >= emit_rows || img.anchor.cell.col >= emit_cols {
                    continue;
                }
                let ext = ext_for_mime(&img.mime);
                let file_path = dir.join(format!("s{sheet_idx}_f{img_idx}.{ext}"));
                if std::fs::write(&file_path, img.data.as_slice()).is_ok() {
                    images_out.push(json!({
                        "col": img.anchor.cell.col,
                        "row": img.anchor.cell.row,
                        "dx": img.anchor.dx,
                        "dy": img.anchor.dy,
                        "w": img.anchor.width.max(1.0),
                        "h": img.anchor.height.max(1.0),
                        "path": file_path.to_string_lossy(),
                    }));
                }
            }
            for (pic_idx, (cref, pic)) in sheet.cell_pictures.iter().enumerate() {
                if cref.row >= emit_rows || cref.col >= emit_cols {
                    continue;
                }
                let ext = ext_for_mime(&pic.mime);
                let file_path = dir.join(format!("s{sheet_idx}_c{pic_idx}.{ext}"));
                if std::fs::write(&file_path, pic.data.as_slice()).is_ok() {
                    let w = col_widths.get(cref.col as usize).copied().unwrap_or(default_cw);
                    let h = row_heights.get(cref.row as usize).copied().unwrap_or(default_rh);
                    images_out.push(json!({
                        "col": cref.col,
                        "row": cref.row,
                        "dx": 0.0,
                        "dy": 0.0,
                        "w": w.max(1.0),
                        "h": h.max(1.0),
                        "path": file_path.to_string_lossy(),
                    }));
                }
            }
        }

        let (freeze_rows, freeze_cols) = sheet.freeze.unwrap_or((0, 0));

        sheets_out.push(json!({
            "name": sheet.name,
            "rowCount": emit_rows,
            "colCount": emit_cols,
            "totalRows": total_rows,
            "totalCols": total_cols,
            "truncated": truncated,
            "showGridlines": sheet.show_gridlines,
            "showHeadings": sheet.show_headings,
            "defaultColWidth": default_cw,
            "defaultRowHeight": default_rh,
            "freezeRows": freeze_rows,
            "freezeCols": freeze_cols,
            "colWidths": col_widths,
            "rowHeights": row_heights,
            "customRows": custom_rows,
            "merges": merges_out,
            "styles": styles_out,
            "cells": cells_out,
            "images": images_out,
        }));
    }

    Ok(json!({ "ok": true, "sheets": sheets_out }))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_GridNativeBridge_nativeReadWorkbook(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    image_cache_dir: JString,
    max_rows_per_sheet: jint,
    max_cols_per_sheet: jint,
) -> jstring {
    let result: Result<Value, String> = (|| {
        let path = read_jstring(&mut env, &input_path)?;
        let img_dir = read_jstring(&mut env, &image_cache_dir)?;
        let r_cap = max_rows_per_sheet.max(0) as usize;
        let c_cap = max_cols_per_sheet.max(0) as usize;

        std::panic::catch_unwind(AssertUnwindSafe(|| {
            read_workbook_json(&path, &img_dir, r_cap, c_cap)
        }))
        .map_err(|_| "native panic reading spreadsheet".to_string())?
    })();

    let payload = match result {
        Ok(v) => v.to_string(),
        Err(e) => json!({ "ok": false, "error": e, "sheets": [] }).to_string(),
    };
    to_jstring(&mut env, &payload)
}
