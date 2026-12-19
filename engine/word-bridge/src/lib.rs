use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use serde_json::json;
use std::path::Path;
use std::sync::Once;
use wordcraft_engine::Session;

static INIT_FONTS: Once = Once::new();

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

    let mut session = Session::new(doc);
    let params = json!({
        "path": output_path,
        "markup": false,
        "strict": false,
    });

    session
        .run("file.save", &params)
        .map_err(|e| format!("file.save failed: {e:?}"))?;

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
        let input: String = env
            .get_string(&input_path)
            .map_err(|e| format!("invalid inputPath: {e}"))?
            .into();
        let output: String = env
            .get_string(&output_path)
            .map_err(|e| format!("invalid outputPath: {e}"))?
            .into();
        let fonts: String = env
            .get_string(&font_dir)
            .map_err(|e| format!("invalid fontDir: {e}"))?
            .into();

        std::panic::catch_unwind(|| convert_document(&input, &output, &fonts))
            .map_err(|_| "native panic inside WordCraft engine".to_string())?
    })();

    let message = match result {
        Ok(()) => String::new(),
        Err(err) => err,
    };

    env.new_string(message)
        .expect("failed to allocate JNI return string")
        .into_raw()
}
