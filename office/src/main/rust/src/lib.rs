//! Office native engine: document tree CRDT + ODF formula engine, exposed to
//! Kotlin via JNI. Pure logic lives in the `crdt` and `formula` modules and is
//! testable with host `cargo test`; the JNI surface lives in `jni_bindings`.

mod crdt;
mod formula;
pub mod numfmt;
pub mod ooxml_package;
pub mod ooxml_units;
pub mod xlsx_strings;
pub mod xml;

use crdt::DocumentTreeCrdt;
use formula::Workbook;
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

fn crdt_registry() -> &'static Mutex<HashMap<i64, DocumentTreeCrdt>> {
    static REG: OnceLock<Mutex<HashMap<i64, DocumentTreeCrdt>>> = OnceLock::new();
    REG.get_or_init(|| Mutex::new(HashMap::new()))
}

fn wb_registry() -> &'static Mutex<HashMap<i64, Workbook>> {
    static REG: OnceLock<Mutex<HashMap<i64, Workbook>>> = OnceLock::new();
    REG.get_or_init(|| Mutex::new(HashMap::new()))
}

fn lock_or_recover<T>(m: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn next_handle() -> i64 {
    static CTR: OnceLock<Mutex<i64>> = OnceLock::new();
    let m = CTR.get_or_init(|| Mutex::new(1));
    let mut g = lock_or_recover(m);
    let h = *g;
    *g += 1;
    h
}

mod jni_bindings {
    use super::*;
    use jni::objects::{JClass, JString};
    use jni::sys::{jboolean, jdouble, jint, jlong, jstring};
    use jni::Env;
    use jni_bridge::jni_fn;

    fn read_string(env: &Env, s: &JString) -> Option<String> {
        s.try_to_string(env).ok()
    }

    fn out_string(env: &mut Env, s: String) -> jstring {
        match env.new_string(s) {
            Ok(o) => o.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    }

    // --- Document tree CRDT ---

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtNew -> jlong; (_class: JClass<'l>, device: JString<'l>) |env| {
        let dev = match read_string(env, &device) {
            Some(v) => v,
            None => return Ok(0),
        };
        let h = next_handle();
        lock_or_recover(crdt_registry()).insert(h, DocumentTreeCrdt::new(dev));
        Ok(h)
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtLoadState; (_class: JClass<'l>, handle: jlong, json: JString<'l>) |env| {
        let json = match read_string(env, &json) {
            Some(v) => v,
            None => return Ok(()),
        };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            if let Some(c) = lock_or_recover(crdt_registry()).get_mut(&handle) {
                c.load_state(&json);
            }
        }));
        Ok(())
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtSerialize -> jstring; (_class: JClass<'l>, handle: jlong) |env| {
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            lock_or_recover(crdt_registry()).get(&handle).map(|c| c.serialize())
        }))
        .unwrap_or(None);
        Ok(out_string(env, out.unwrap_or_default()))
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtApply; (_class: JClass<'l>, handle: jlong, ops_json: JString<'l>) |env| {
        let ops_json = match read_string(env, &ops_json) {
            Some(v) => v,
            None => return Ok(()),
        };
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            let ops: Vec<crdt::Node> = match serde_json::from_str(&ops_json) {
                Ok(v) => v,
                Err(_) => return,
            };
            if let Some(c) = lock_or_recover(crdt_registry()).get_mut(&handle) {
                c.apply(&ops);
            }
        }));
        Ok(())
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtUpdate -> jstring; (_class: JClass<'l>, handle: jlong, xml: JString<'l>) |env| {
        let xml = match read_string(env, &xml) {
            Some(v) => v,
            None => return Ok(out_string(env, "[]".to_string())),
        };
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            lock_or_recover(crdt_registry()).get_mut(&handle).map(|c| {
                let ops = c.update(&xml);
                serde_json::to_string(&ops).unwrap_or_else(|_| "[]".to_string())
            })
        }))
        .unwrap_or(None);
        Ok(out_string(env, out.unwrap_or_else(|| "[]".to_string())))
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtRender -> jstring; (_class: JClass<'l>, handle: jlong) |env| {
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            lock_or_recover(crdt_registry()).get(&handle).map(|c| c.render())
        }))
        .unwrap_or(None);
        Ok(out_string(env, out.unwrap_or_default()))
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtToStateNodesJson -> jstring; (_class: JClass<'l>, handle: jlong) |env| {
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            lock_or_recover(crdt_registry()).get(&handle).map(|c| c.to_state_nodes_json())
        }))
        .unwrap_or(None);
        Ok(out_string(env, out.unwrap_or_else(|| "[]".to_string())))
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_crdtFree; (_class: JClass<'l>, handle: jlong) |env| {
        let _ = env;
        lock_or_recover(crdt_registry()).remove(&handle);
        Ok(())
    } }

    // --- ODF formula engine ---

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_nativeCreateWorkbook -> jlong; (_class: JClass<'l>, json: JString<'l>, now_millis: jlong) |env| {
        let json = match read_string(env, &json) {
            Some(v) => v,
            None => return Ok(0),
        };
        let wb = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            Workbook::from_json(&json, now_millis)
        }))
        .unwrap_or(None);
        match wb {
            Some(w) => {
                let h = next_handle();
                lock_or_recover(wb_registry()).insert(h, w);
                Ok(h)
            }
            None => Ok(0),
        }
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_nativeDisplayValue -> jstring; (_class: JClass<'l>, handle: jlong, sheet_idx: jint, row: jint, col: jint) |env| {
        let Ok(s_idx) = usize::try_from(sheet_idx) else {
            return Ok(std::ptr::null_mut());
        };
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            lock_or_recover(wb_registry())
                .get(&handle)
                .map(|w| w.display_value(s_idx, row, col))
        }))
        .unwrap_or(None);
        match out {
            Some(s) => Ok(out_string(env, s)),
            None => Ok(std::ptr::null_mut()),
        }
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_nativeIsNumeric -> jboolean; (_class: JClass<'l>, handle: jlong, sheet_idx: jint, row: jint, col: jint) |env| {
        let _ = env;
        let Ok(s_idx) = usize::try_from(sheet_idx) else {
            return Ok(false);
        };
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            lock_or_recover(wb_registry())
                .get(&handle)
                .map(|w| w.is_numeric(s_idx, row, col))
        }))
        .unwrap_or(None);
        match out {
            Some(true) => Ok(true),
            _ => Ok(false),
        }
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_nativeFree; (_class: JClass<'l>, handle: jlong) |env| {
        let _ = env;
        lock_or_recover(wb_registry()).remove(&handle);
        Ok(())
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_nativeFormatValue -> jstring; (_class: JClass<'l>, value: jdouble, number_format_json: JString<'l>) |env| {
        let nf_json = read_string(env, &number_format_json).unwrap_or_default();
        let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            formula::format_value_json(value, &nf_json)
        }))
        .unwrap_or_else(|_| String::new());
        Ok(out_string(env, out))
    } }

    // Excel number-format code → the ODF number-style model, as JSON. `null` (a JSON `null`)
    // means "General"/text, i.e. no explicit style — matching `ExcelNumFmt.parse` returning null.
    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_numFmtParse -> jstring; (_class: JClass<'l>, code: JString<'l>) |env| {
        let Some(code) = read_string(env, &code) else {
            return Ok(out_string(env, "null".to_string()));
        };
        let json = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            crate::numfmt::parse(&code)
                .map(|f| serde_json::to_string(&f).unwrap_or_else(|_| "null".into()))
                .unwrap_or_else(|| "null".into())
        }))
        .unwrap_or_else(|_| "null".into());
        Ok(out_string(env, json))
    } }

    // Builtin `numFmtId` → the ODF number-style model, as JSON, or `null`.
    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_numFmtForBuiltin -> jstring; (_class: JClass<'l>, id: jint) |env| {
        let json = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            crate::numfmt::for_builtin(id)
                .map(|f| serde_json::to_string(&f).unwrap_or_else(|_| "null".into()))
                .unwrap_or_else(|| "null".into())
        }))
        .unwrap_or_else(|_| "null".into());
        Ok(out_string(env, json))
    } }

    jni_fn! { Java_com_vayunmathur_office_util_OfficeNative_numFmtIsDateTimeBuiltin -> jboolean; (_class: JClass<'l>, id: jint) |env| {
        let _ = env;
        Ok(crate::numfmt::is_date_time_builtin(id) as jboolean)
    } }
}
