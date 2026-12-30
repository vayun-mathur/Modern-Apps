pub mod crypto;
pub mod noise;
pub mod packet;
mod sleepyinstant;
pub mod tun;

pub mod x25519 {
    pub use x25519_dalek::{PublicKey, ReusableSecret, StaticSecret};
}

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jbyteArray, jlong, jstring};
use jni::{Env, EnvUnowned};
use jni_bridge::jni_fn;
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};

type Handle = u64;
struct Entry {
    tunn: noise::Tunn,
    _table: noise::index_table::IndexTable,
    _rl: Arc<noise::rate_limiter::RateLimiter>,
}
static TUNNELS: OnceLock<Mutex<HashMap<Handle, Entry>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);
fn lock_reg() -> MutexGuard<'static, HashMap<Handle, Entry>> {
    TUNNELS.get_or_init(|| Mutex::new(HashMap::new())).lock().unwrap_or_else(|e| e.into_inner())
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

pub(crate) fn hex_decode(s: &str) -> Option<Vec<u8>> {
    let bytes = s.as_bytes();
    if bytes.len() % 2 != 0 {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len() / 2);
    for pair in bytes.chunks_exact(2) {
        let hi = hex_nibble(*pair.first()?)?;
        let lo = hex_nibble(*pair.get(1)?)?;
        out.push((hi << 4) | lo);
    }
    Some(out)
}

#[cfg(test)]
pub(crate) fn hex_encode(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

#[cfg(test)]
pub(crate) fn hex_encode_upper(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

fn decode_key(s: &str) -> Option<[u8; 32]> {
    let clean = s.trim();
    let bytes = if clean.len() == 44 && clean.ends_with('=') {
        use base64::Engine;
        base64::engine::general_purpose::STANDARD.decode(clean).ok()?
    } else if clean.len() == 43 {
        use base64::Engine;
        base64::engine::general_purpose::STANDARD.decode(format!("{clean}=")).ok()?
    } else if clean.len() == 64 {
        hex_decode(clean)?
    } else {
        use base64::Engine;
        base64::engine::general_purpose::STANDARD
            .decode(clean)
            .or_else(|_| base64::engine::general_purpose::URL_SAFE_NO_PAD.decode(clean))
            .ok()?
    };
    if bytes.len() != 32 {
        return None;
    }
    let mut arr = [0u8; 32];
    arr.copy_from_slice(&bytes);
    Some(arr)
}
fn b64e(k: &[u8]) -> String {
    use base64::Engine;
    base64::engine::general_purpose::STANDARD.encode(k)
}
/// Parses the optional preshared key: empty means absent (`Ok(None)`), a
/// 32-byte key means present (`Ok(Some(..))`), and anything else is an error.
/// Collapsing the error case into `None` would silently build a tunnel
/// without the configured preshared key instead of failing tunnel creation.
fn parse_psk(s: &str) -> Result<Option<[u8; 32]>, ()> {
    if s.trim().is_empty() {
        return Ok(None);
    }
    decode_key(s).map(Some).ok_or(())
}
/// Infallible OS RNG adapter for `CryptoRng`-bounded APIs (`random_from_rng`).
/// Seeds a `StdRng` from `SysRng`; OS RNG failure is unrecoverable on Android,
/// so this expect-matches the pre-existing `from_entropy().unwrap()` behavior.
pub(crate) fn os_rng() -> rand::rngs::StdRng {
    use rand::SeedableRng;
    let mut sys = rand::rngs::SysRng;
    rand::rngs::StdRng::try_from_rng(&mut sys).expect("OS RNG unavailable")
}
fn js_to_rs(env: &Env, js: &JString) -> String {
    js.try_to_string(env).unwrap_or_default()
}
fn rs_to_js(env: &mut Env, s: &str) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn parse_keepalive(keepalive: i32) -> Option<u16> {
    if keepalive <= 0 {
        None
    } else {
        Some(u16::try_from(keepalive).unwrap_or(u16::MAX))
    }
}

fn valid_handle(handle: jlong) -> Option<Handle> {
    u64::try_from(handle).ok().filter(|&h| h > 0)
}

#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_vpn_util_VpnNative_init<'l>(
    _env: EnvUnowned<'l>,
    _class: JClass<'l>,
) {
}

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_generatePrivateKey -> jstring; (_class: JClass<'l>) |env| {
    let secret = x25519_dalek::StaticSecret::random_from_rng(&mut crate::os_rng());
    Ok(rs_to_js(env, &b64e(secret.as_bytes())))
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_derivePublicKey -> jstring; (_class: JClass<'l>, priv_j: JString<'l>) |env| {
    let ps = js_to_rs(env, &priv_j);
    let Some(pb) = decode_key(&ps) else {
        return Ok(rs_to_js(env, ""));
    };
    let secret = x25519_dalek::StaticSecret::from(pb);
    Ok(rs_to_js(env, &b64e(x25519_dalek::PublicKey::from(&secret).as_bytes())))
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_newTunnel -> jlong; (_class: JClass<'l>, priv_j: JString<'l>, peer_j: JString<'l>, psk_j: JString<'l>, keepalive: i32) |env| {
    let priv_s = js_to_rs(env, &priv_j);
    let peer_s = js_to_rs(env, &peer_j);
    let psk_s = js_to_rs(env, &psk_j);
    let Some(priv_b) = decode_key(&priv_s) else {
        return Ok(-1);
    };
    let Some(peer_b) = decode_key(&peer_s) else {
        return Ok(-2);
    };
    let psk = match parse_psk(&psk_s) {
        Ok(p) => p,
        Err(()) => return Ok(-3),
    };
    let ka = parse_keepalive(keepalive);
    let sec = x25519_dalek::StaticSecret::from(priv_b);
    let pubk = x25519_dalek::PublicKey::from(peer_b);
    let table = noise::index_table::IndexTable::from_os_rng();
    let rl = Arc::new(noise::rate_limiter::RateLimiter::new(
        &x25519_dalek::PublicKey::from(&sec),
        100,
    ));
    let tunn = noise::Tunn::new(sec, pubk, psk, ka, table.clone(), rl.clone());
    let h = NEXT.fetch_add(1, Ordering::Relaxed);
    lock_reg().insert(h, Entry { tunn, _table: table, _rl: rl });
    Ok(h as jlong)
} }

#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_vpn_util_VpnNative_freeTunnel<'l>(
    _env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
) {
    if let Some(h) = valid_handle(handle) {
        lock_reg().remove(&h);
    }
}

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_formatHandshakeInit -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
    let null = std::ptr::null_mut();
    let Some(h) = valid_handle(handle) else {
        return Ok(null);
    };
    let mut guard = lock_reg();
    let e = match guard.get_mut(&h) {
        Some(x) => x,
        None => return Ok(null),
    };
    let pkt = match e.tunn.format_handshake_initiation(false) {
        Some(p) => p,
        None => return Ok(null),
    };
    Ok(env.byte_array_from_slice(pkt.as_bytes()).map(|a| a.into_raw()).unwrap_or(null))
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_consumeIncomingPacketDetailed -> jbyteArray; (_class: JClass<'l>, handle: jlong, bytes: JByteArray<'l>) |env| {
    let null = std::ptr::null_mut();
    let Some(h) = valid_handle(handle) else {
        return Ok(null);
    };
    let slice = match env.convert_byte_array(&bytes) {
        Ok(b) => b,
        Err(_) => return Ok(null),
    };
    let mut guard = lock_reg();
    let e = match guard.get_mut(&h) {
        Some(x) => x,
        None => return Ok(null),
    };
    let pkt = packet::Packet::from_bytes(bytes::BytesMut::from(&slice[..]));
    let wg = match pkt.try_into_wg() {
        Ok(p) => p,
        Err(_) => return Ok(null),
    };
    let res = e.tunn.handle_incoming_packet(wg);
    let (tag, payload) = match res {
        noise::TunnResult::WriteToNetwork(p) => {
            let o: packet::Packet = p.into();
            (1u8, o.as_bytes().to_vec())
        }
        noise::TunnResult::WriteToTunnel(p) => {
            if p.is_empty() {
                (3u8, Vec::new())
            } else {
                (2u8, p.as_bytes().to_vec())
            }
        }
        _ => return Ok(null),
    };
    let mut out = Vec::with_capacity(1 + payload.len());
    out.push(tag);
    out.extend_from_slice(&payload);
    Ok(env.byte_array_from_slice(&out).map(|a| a.into_raw()).unwrap_or(null))
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_drainQueuedPacket -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
    let null = std::ptr::null_mut();
    let Some(h) = valid_handle(handle) else {
        return Ok(null);
    };
    let mut guard = lock_reg();
    let e = match guard.get_mut(&h) {
        Some(x) => x,
        None => return Ok(null),
    };
    let mut mtu = tun::MtuWatcher::new(1280);
    let Some(kind) = e.tunn.pop_queued_packet(Some(&mut mtu)) else {
        return Ok(null);
    };
    let out: packet::Packet = kind.into();
    Ok(env.byte_array_from_slice(out.as_bytes()).map(|a| a.into_raw()).unwrap_or(null))
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_encapsulate -> jbyteArray; (_class: JClass<'l>, handle: jlong, ip_bytes: JByteArray<'l>) |env| {
    let null = std::ptr::null_mut();
    let Some(h) = valid_handle(handle) else {
        return Ok(null);
    };
    let slice = match env.convert_byte_array(&ip_bytes) {
        Ok(b) => b,
        Err(_) => return Ok(null),
    };
    let mut guard = lock_reg();
    let e = match guard.get_mut(&h) {
        Some(x) => x,
        None => return Ok(null),
    };
    let pkt = packet::Packet::from_bytes(bytes::BytesMut::from(&slice[..]));
    let mut mtu = tun::MtuWatcher::new(1280);
    let Some(kind) = e.tunn.handle_outgoing_packet(pkt, Some(&mut mtu)) else {
        return Ok(null);
    };
    let out: packet::Packet = kind.into();
    Ok(env.byte_array_from_slice(out.as_bytes()).map(|a| a.into_raw()).unwrap_or(null))
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_tickTimersDetailed -> jbyteArray; (_class: JClass<'l>, handle: jlong) |env| {
    let null = std::ptr::null_mut();
    let Some(h) = valid_handle(handle) else {
        return Ok(null);
    };
    let mut guard = lock_reg();
    let e = match guard.get_mut(&h) {
        Some(x) => x,
        None => return Ok(null),
    };
    Ok(match e.tunn.update_timers() {
        Ok(Some(kind)) => {
            let out: packet::Packet = kind.into();
            let mut buf = vec![1u8];
            buf.extend_from_slice(out.as_bytes());
            env.byte_array_from_slice(&buf).map(|a| a.into_raw()).unwrap_or(null)
        }
        _ => null,
    })
} }

jni_fn! { Java_com_vayunmathur_vpn_util_VpnNative_getStats -> jstring; (_class: JClass<'l>, handle: jlong) |env| {
    let Some(h) = valid_handle(handle) else {
        return Ok(std::ptr::null_mut());
    };
    let guard = lock_reg();
    let e = match guard.get(&h) {
        Some(x) => x,
        None => return Ok(std::ptr::null_mut()),
    };
    let (time, tx, rx, loss, rtt) = e.tunn.stats();
    let s = format!(
        "{{\"handshakeMs\":{},\"tx\":{},\"rx\":{},\"loss\":{},\"rtt\":{}}}",
        time.map(|d| d.as_millis() as u64).unwrap_or(0),
        tx,
        rx,
        loss,
        rtt.unwrap_or(0)
    );
    Ok(rs_to_js(env, &s))
} }

#[cfg(test)]
mod tests {
    use super::decode_key;

    #[test]
    fn decode_key_base64_and_hex() {
        let key = [0xABu8; 32];
        let b64 = crate::b64e(&key);
        assert_eq!(decode_key(&b64), Some(key));
        assert_eq!(decode_key(&crate::hex_encode(&key)), Some(key));
        // whitespace trimmed
        assert_eq!(decode_key(&format!("  {b64}  ")), Some(key));
    }

    #[test]
    fn decode_key_rejects_bad() {
        assert_eq!(decode_key(""), None);
        assert_eq!(decode_key("not-a-key!!!"), None);
        // valid base64 but wrong length (16 bytes)
        assert_eq!(decode_key(&crate::b64e(&[0u8; 16])), None);
        // 32-byte hex of wrong length
        assert_eq!(decode_key(&crate::hex_encode(&[0u8; 31])), None);
    }

    #[test]
    fn b64e_and_os_rng_and_key_edges() {
        assert_eq!(crate::b64e(&[0u8; 32]).len(), 44);
        assert_eq!(decode_key(&crate::b64e(&[0u8; 32])), Some([0u8; 32]));
        assert_eq!(decode_key("===="), None);
        assert_eq!(decode_key(&crate::hex_encode_upper(&[7u8; 32])), Some([7u8; 32]));
        use rand::Rng;
        let mut rng = crate::os_rng();
        let a = rng.next_u64();
        let b = rng.next_u64();
        assert_ne!(a, b);
    }

    #[test]
    fn mtu_watcher_arithmetic() {
        let base = crate::tun::MtuWatcher::new(1280);
        assert_eq!(base.clone().get(), 1280);
        let bigger = base.clone().increase(100).unwrap();
        let mut bigger = bigger;
        assert_eq!(bigger.get(), 1380);
        let smaller = crate::tun::MtuWatcher::new(1280).decrease(280).unwrap();
        let mut smaller = smaller;
        assert_eq!(smaller.get(), 1000);
        // Overflow of the i16 modifier / oversized step is rejected.
        assert!(crate::tun::MtuWatcher::new(1280).increase(u16::MAX).is_none());
        let mut low = crate::tun::MtuWatcher::new(100).decrease(1000).unwrap();
        assert_eq!(low.get(), 0);
    }

    #[test]
    fn sleepy_instant_monotonic() {
        let t0 = crate::sleepyinstant::Instant::now();
        let t1 = crate::sleepyinstant::Instant::now();
        assert!(t1.checked_duration_since(t0).is_some());
        assert_eq!(t0.checked_duration_since(t1), None);
        assert_eq!(t0.duration_since(t1), std::time::Duration::ZERO);
        assert!(t0.elapsed() >= std::time::Duration::ZERO);
    }

    #[test]
    fn parse_psk_distinguishes_absent_valid_and_invalid() {
        assert_eq!(crate::parse_psk(""), Ok(None));
        assert_eq!(crate::parse_psk("  "), Ok(None));
        let key = [3u8; 32];
        assert_eq!(crate::parse_psk(&crate::b64e(&key)), Ok(Some(key)));
        // Non-empty but not a 32-byte key: an error, never silently absent.
        assert_eq!(crate::parse_psk("not-a-key!!!"), Err(()));
        assert_eq!(crate::parse_psk("cHNr"), Err(())); // valid base64, 3 bytes
        assert_eq!(crate::parse_psk(&crate::b64e(&[0u8; 16])), Err(()));
    }

    #[test]
    fn decode_key_unpadded_base64() {
        let key = [1u8; 32];
        let b64 = crate::b64e(&key);
        let unpadded = b64.trim_end_matches('=');
        assert_eq!(unpadded.len(), 43);
        assert_eq!(decode_key(unpadded), Some(key));
    }

    #[test]
    fn parse_keepalive_clamps_instead_of_truncating_u16() {
        assert_eq!(crate::parse_keepalive(-10), None);
        assert_eq!(crate::parse_keepalive(0), None);
        assert_eq!(crate::parse_keepalive(25), Some(25));
        assert_eq!(crate::parse_keepalive(65535), Some(65535));
        // Previously `65536 as u16` wrapped to 0 (disabling keepalive) and `65537 as u16` wrapped to 1s.
        assert_eq!(crate::parse_keepalive(65536), Some(u16::MAX));
        assert_eq!(crate::parse_keepalive(100_000), Some(u16::MAX));
        assert_eq!(crate::valid_handle(-1), None);
        assert_eq!(crate::valid_handle(0), None);
        assert_eq!(crate::valid_handle(42), Some(42));
    }
}
