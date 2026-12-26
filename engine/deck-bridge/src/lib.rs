use deckcraft_model::Presentation;
use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jstring};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::panic::AssertUnwindSafe;
use std::sync::{Mutex, Once};

static INIT_FONTS: Once = Once::new();
static CACHED_DECK: Mutex<Option<CachedDeck>> = Mutex::new(None);

struct CachedDeck {
    path: String,
    pres: Presentation,
}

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

fn init_font_dir(font_dir: &str) {
    if !font_dir.is_empty() {
        INIT_FONTS.call_once(|| {
            // SAFETY: Called once before DeckCraft initializes font discovery.
            unsafe {
                std::env::set_var("CRAFT_FONTS_DIR", font_dir);
            }
        });
    }
}

fn load_presentation(input_path: &str) -> Result<Presentation, String> {
    let bytes = std::fs::read(input_path)
        .map_err(|e| format!("failed to read presentation: {e}"))?;

    if deckcraft_pptx::is_encrypted(&bytes) {
        return Err("This presentation is password-protected.".into());
    }

    if deckcraft_pptx::sniff(&bytes) {
        return deckcraft_pptx::import(&bytes)
            .map_err(|e| format!("PPTX import failed: {e:?}"));
    }

    if deckcraft_ppt::sniff(&bytes) {
        return deckcraft_ppt::import(&bytes)
            .map_err(|e| format!("PPT import failed: {e:?}"));
    }

    let lower = input_path.to_ascii_lowercase();
    if lower.ends_with(".ppt") || lower.ends_with(".pot") || lower.ends_with(".pps") {
        deckcraft_ppt::import(&bytes).map_err(|e| format!("PPT import failed: {e:?}"))
    } else {
        deckcraft_pptx::import(&bytes).map_err(|e| format!("PPTX import failed: {e:?}"))
    }
}

fn with_cached_deck<T>(
    input_path: &str,
    font_dir: &str,
    f: impl FnOnce(&Presentation) -> Result<T, String>,
) -> Result<T, String> {
    init_font_dir(font_dir);
    let mut guard = CACHED_DECK
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());

    let needs_load = match guard.as_ref() {
        Some(cached) => cached.path != input_path,
        None => true,
    };

    if needs_load {
        let pres = load_presentation(input_path)?;
        *guard = Some(CachedDeck {
            path: input_path.to_string(),
            pres,
        });
    }

    let cached = guard
        .as_ref()
        .ok_or_else(|| "presentation cache unavailable".to_string())?;
    f(&cached.pres)
}

fn extract_link_target(
    val: &Value,
    slide_id_map: &HashMap<u32, usize>,
    slide_count: usize,
    current_idx: usize,
) -> Option<(&'static str, Value)> {
    if let Some(url) = val.get("url").and_then(Value::as_str).filter(|s| !s.trim().is_empty()) {
        return Some(("uri", json!(url.trim())));
    }
    if let Some(action) = val.get("action") {
        if let Some(s) = action.as_str() {
            return match s {
                "NextSlide" | "nextSlide" if current_idx + 1 < slide_count => {
                    Some(("slide", json!(current_idx + 1)))
                }
                "PrevSlide" | "PreviousSlide" | "prevSlide" if current_idx > 0 => {
                    Some(("slide", json!(current_idx - 1)))
                }
                "FirstSlide" | "firstSlide" if slide_count > 0 => Some(("slide", json!(0))),
                "LastSlide" | "lastSlide" if slide_count > 0 => {
                    Some(("slide", json!(slide_count - 1)))
                }
                _ => None,
            };
        }
        if let Some(obj) = action.as_object() {
            if let Some(slide_obj) = obj.get("Slide").or_else(|| obj.get("slide")) {
                let raw_id = slide_obj
                    .as_u64()
                    .or_else(|| slide_obj.get("slide").and_then(Value::as_u64));
                if let Some(id) = raw_id {
                    if let Some(&target_idx) = slide_id_map.get(&(id as u32)) {
                        return Some(("slide", json!(target_idx)));
                    }
                }
            }
            if let Some(url) = obj
                .get("Url")
                .or_else(|| obj.get("Uri"))
                .and_then(|v| v.as_str().or_else(|| v.get("url").and_then(Value::as_str)))
                .filter(|s| !s.trim().is_empty())
            {
                return Some(("uri", json!(url.trim())));
            }
        }
    }
    None
}

fn open_deck(input_path: &str, font_dir: &str) -> Result<Value, String> {
    with_cached_deck(input_path, font_dir, |pres| {
        let hidden: Vec<bool> = pres.slides.iter().map(|s| s.hidden).collect();
        Ok(json!({
            "ok": true,
            "slideCount": pres.slides.len(),
            "widthPt": pres.slide_size.width.max(1.0),
            "heightPt": pres.slide_size.height.max(1.0),
            "hiddenSlides": hidden,
        }))
    })
}

fn render_slide_to_png(
    input_path: &str,
    slide_index: i32,
    target_width_px: i32,
    output_png_path: &str,
    font_dir: &str,
) -> Result<Value, String> {
    if slide_index < 0 {
        return Err("slideIndex must be >= 0".into());
    }

    with_cached_deck(input_path, font_dir, |pres| {
        let idx = slide_index as usize;
        if idx >= pres.slides.len() {
            return Err(format!("slide index {idx} out of range (total {})", pres.slides.len()));
        }

        let sw = pres.slide_size.width.max(1.0);
        let sh = pres.slide_size.height.max(1.0);
        let scale = (target_width_px.clamp(240, 2560) as f64 / sw).clamp(0.25, 4.0);

             let mut opts = deckcraft_render::RenderOpts::default();
     opts.scale = scale;
     opts.edit = false;
     opts.show_hidden = true;
     opts.threads = std::thread::available_parallelism()
         .map(|n| n.get().clamp(1, 4) as u16)
         .unwrap_or(2);

     let img = deckcraft_render::render_slide(pres, idx, &opts);
     let encoded = img.to_jpeg(90);
     if encoded.is_empty() {
         return Err("DeckCraft returned an empty slide image.".into());
     }

     if let Some(parent) = std::path::Path::new(output_png_path).parent() {
         let _ = std::fs::create_dir_all(parent);
     }
     std::fs::write(output_png_path, &encoded)
         .map_err(|e| format!("failed to write slide image: {e}"))?;

        let slide_id_map: HashMap<u32, usize> = pres
            .slides
            .iter()
            .enumerate()
            .map(|(i, s)| (s.id.0, i))
            .collect();

        let placed = deckcraft_render::place_slide_with(pres, idx, &opts);
        let mut links: Vec<Value> = Vec::new();
        for pl in placed.links {
            let Ok(link_val) = serde_json::to_value(&pl.link) else {
                continue;
            };
            let Some((kind, target)) =
                extract_link_target(&link_val, &slide_id_map, pres.slides.len(), idx)
            else {
                continue;
            };
            let x1 = (pl.rect.x0 / sw).clamp(0.0, 1.0);
            let y1 = (pl.rect.y0 / sh).clamp(0.0, 1.0);
            let x2 = (pl.rect.x1 / sw).clamp(0.0, 1.0);
            let y2 = (pl.rect.y1 / sh).clamp(0.0, 1.0);
            if x2 <= x1 || y2 <= y1 {
                continue;
            }
            if kind == "uri" {
                links.push(json!({ "x1": x1, "y1": y1, "x2": x2, "y2": y2, "type": "uri", "url": target }));
            } else {
                links.push(json!({ "x1": x1, "y1": y1, "x2": x2, "y2": y2, "type": "slide", "slide": target }));
            }
        }

        Ok(json!({
            "ok": true,
            "width": img.width,
            "height": img.height,
            "links": links,
        }))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_DeckNativeBridge_nativeOpenDeck(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    font_dir: JString,
) -> jstring {
    let result: Result<Value, String> = (|| {
        let path = read_jstring(&mut env, &input_path)?;
        let fonts = read_jstring(&mut env, &font_dir)?;
        std::panic::catch_unwind(AssertUnwindSafe(|| open_deck(&path, &fonts)))
            .map_err(|_| "native panic opening presentation".to_string())?
    })();

    let payload = match result {
        Ok(v) => v.to_string(),
        Err(e) => json!({ "ok": false, "error": e }).to_string(),
    };
    to_jstring(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_DeckNativeBridge_nativeRenderSlide(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    slide_index: jint,
    target_width_px: jint,
    output_png_path: JString,
    font_dir: JString,
) -> jstring {
    let result: Result<Value, String> = (|| {
        let path = read_jstring(&mut env, &input_path)?;
        let out_png = read_jstring(&mut env, &output_png_path)?;
        let fonts = read_jstring(&mut env, &font_dir)?;
        std::panic::catch_unwind(AssertUnwindSafe(|| {
            render_slide_to_png(&path, slide_index, target_width_px, &out_png, &fonts)
        }))
        .map_err(|_| "native panic rendering slide".to_string())?
    })();

    let payload = match result {
        Ok(v) => v.to_string(),
        Err(e) => json!({ "ok": false, "error": e }).to_string(),
    };
    to_jstring(&mut env, &payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_leafpress_app_engine_DeckNativeBridge_nativeCloseDeck(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(mut guard) = CACHED_DECK.lock() {
        *guard = None;
    }
}
