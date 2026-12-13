mod gl;
mod font;
mod model;
mod ui;

use std::sync::Mutex;
use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jfloat, jint, jstring, JNI_FALSE, JNI_TRUE};
use crate::ui::App;

static APP: Mutex<Option<App>> = Mutex::new(None);

fn with_app<R>(f: impl FnOnce(&mut App) -> R) -> R {
    let mut guard = APP.lock().unwrap();
    let app = guard.get_or_insert_with(App::new);
    f(app)
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_initGl(_env: JNIEnv, _cls: JClass) {
    with_app(|app| unsafe {
        app.r.gl = gl::init_ctx();
        app.r.font.invalidate_gl();
        app.r.textures.clear();
        app.s.dirty = true;
    });
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_resizeGl(_env: JNIEnv, _cls: JClass, w: jint, h: jint) {
    with_app(|app| unsafe {
        app.r.sw = (w.max(1)) as f32;
        app.r.sh = (h.max(1)) as f32;
        gl::glViewport(0, 0, w, h);
        app.s.dirty = true;
    });
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_loadFont(
    env: JNIEnv,
    _cls: JClass,
    primary: JByteArray,
    fallback: JByteArray,
) {
    let p = env.convert_byte_array(&primary).unwrap_or_default();
    let f = env.convert_byte_array(&fallback).unwrap_or_default();
    with_app(|app| {
        app.r.font.load_bytes(&p, &f);
        app.s.dirty = true;
    });
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_frame(_env: JNIEnv, _cls: JClass, dt: jfloat) -> jint {
    with_app(|app| if app.render(dt.clamp(0.001, 0.05)) { 1 } else { 0 })
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_pushJson(mut env: JNIEnv, _cls: JClass, json: JString) {
    if let Ok(js) = env.get_string(&json) {
        let s: String = js.into();
        with_app(|app| app.push_json(&s));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_setTex(mut env: JNIEnv, _cls: JClass, key: JString, tex_id: jint) {
    if let Ok(ks) = env.get_string(&key) {
        let k: String = ks.into();
        with_app(|app| {
            if tex_id <= 0 { app.r.textures.remove(&k); }
            else { app.r.textures.insert(k, tex_id as u32); }
            app.s.dirty = true;
        });
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_onKey(
    _env: JNIEnv,
    _cls: JClass,
    key_code: jint,
    action: jint,
    repeat: jint,
    unicode: jint,
) -> jboolean {
    let handled = with_app(|app| app.on_key(key_code, action, repeat, unicode));
    if handled { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_pollCommand(mut env: JNIEnv, _cls: JClass) -> jstring {
    let cmd = with_app(|app| app.s.cmds.pop_front());
    match cmd {
        Some(c) => env.new_string(c).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_tv_rustapp_RustBridge_pasteText(mut env: JNIEnv, _cls: JClass, text: JString) {
    if let Ok(ts) = env.get_string(&text) {
        let s: String = ts.into();
        with_app(|app| {
            if app.s.kb_open {
                app.s.kb_val.push_str(&s);
                app.s.dirty = true;
            }
        });
    }
}
