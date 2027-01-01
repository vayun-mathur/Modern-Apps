//! JNI bindings for stateful Signal protocol operations and sans-I/O CDSI SGX attestation
//! on `com.vayunmathur.communicate.service.SignalCryptoNative`.

use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong};
use jni_bridge::jni_fn;
use libsignal_protocol::{IdentityKey, IdentityKeyPair, PrivateKey};

use crate::jni_crypto::{finish_framed, read_bytes, read_opt_bytes, read_string};
use crate::jni_store::{
    JniIdentityStore, JniKyberPreKeyStore, JniPreKeyStore, JniSenderKeyStore, JniSessionStore,
    JniSignedPreKeyStore, JniStoreContext,
};
use crate::protocol_ops::{self, EncryptedMessageData, PreKeyBundleInput, StoreViews};
use crate::{decode_bytes_list, push_i32, push_len_bytes, SignalError, StatusCode};

fn build_identity(pub_bytes: &[u8], priv_bytes: &[u8]) -> Result<IdentityKeyPair, SignalError> {
    let pub_key = IdentityKey::decode(pub_bytes)
        .map_err(|e| SignalError::invalid_arg(format!("invalid local identity public key: {e}")))?;
    let priv_key = PrivateKey::deserialize(priv_bytes).map_err(|e| {
        SignalError::invalid_arg(format!("invalid local identity private key: {e}"))
    })?;
    Ok(IdentityKeyPair::new(pub_key, priv_key))
}

fn encode_encrypted(enc: &EncryptedMessageData) -> Result<Vec<u8>, SignalError> {
    let mut out = Vec::with_capacity(12 + enc.data.len());
    push_i32(&mut out, enc.ciphertext_type);
    push_i32(&mut out, i32::from_ne_bytes(enc.remote_registration_id.to_ne_bytes()));
    push_len_bytes(&mut out, &enc.data)?;
    Ok(out)
}

fn map_store_result<T>(
    ctx: &JniStoreContext<'_, '_>,
    res: Result<T, SignalError>,
) -> Result<T, SignalError> {
    if ctx.took_reused_base_key() {
        return Err(SignalError::new(
            StatusCode::ReusedBaseKey,
            "reused Kyber last-resort base key",
        ));
    }
    res
}

jni_fn! {
    /// Encrypt a 1:1 DM message.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeEncryptDM -> jbyteArray;
    (
        _class: JClass<'l>,
        own_aci: JString<'l>,
        own_device_id: jint,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        recipient_aci: JString<'l>,
        recipient_device_id: jint,
        padded_plaintext: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let o_aci = read_string(env, &own_aci)?;
            let r_aci = read_string(env, &recipient_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let pt = read_bytes(env, &padded_plaintext)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut session = JniSessionStore(&ctx);
            let mut identity = JniIdentityStore(&ctx);
            let enc = protocol_ops::run_encrypt_dm(
                &o_aci,
                u32::from_ne_bytes(own_device_id.to_ne_bytes()),
                &r_aci,
                u32::from_ne_bytes(recipient_device_id.to_ne_bytes()),
                &pt,
                &mut session,
                &mut identity,
            )?;
            encode_encrypted(&enc)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Decrypt a 1:1 DM message.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeDecryptDM -> jbyteArray;
    (
        _class: JClass<'l>,
        own_aci: JString<'l>,
        own_device_id: jint,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        sender_aci: JString<'l>,
        sender_device_id: jint,
        is_pre_key: jboolean,
        ciphertext: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let o_aci = read_string(env, &own_aci)?;
            let s_aci = read_string(env, &sender_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let ct = read_bytes(env, &ciphertext)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut session = JniSessionStore(&ctx);
            let mut identity = JniIdentityStore(&ctx);
            let mut pre_key = JniPreKeyStore(&ctx);
            let signed_pre_key = JniSignedPreKeyStore(&ctx);
            let mut kyber_pre_key = JniKyberPreKeyStore(&ctx);
            let mut sender_key = JniSenderKeyStore(&ctx);
            let mut views = StoreViews {
                session: &mut session,
                identity: &mut identity,
                pre_key: &mut pre_key,
                signed_pre_key: &signed_pre_key,
                kyber_pre_key: &mut kyber_pre_key,
                sender_key: &mut sender_key,
            };
            let out = protocol_ops::run_decrypt_dm(
                &o_aci,
                u32::from_ne_bytes(own_device_id.to_ne_bytes()),
                &s_aci,
                u32::from_ne_bytes(sender_device_id.to_ne_bytes()),
                is_pre_key,
                &ct,
                &mut views,
            );
            map_store_result(&ctx, out)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Process a peer's `PreKeyBundle` to establish a PQXDH session.
    #[allow(clippy::too_many_arguments)]
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeProcessPreKeyBundle -> jbyteArray;
    (
        _class: JClass<'l>,
        own_aci: JString<'l>,
        own_device_id: jint,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        recipient_aci: JString<'l>,
        recipient_device_id: jint,
        bundle_reg_id: jint,
        pre_key_id: jint,
        pre_key_pub: JByteArray<'l>,
        signed_pre_key_id: jint,
        signed_pre_key_pub: JByteArray<'l>,
        signed_pre_key_sig: JByteArray<'l>,
        peer_identity_key: JByteArray<'l>,
        kyber_pre_key_id: jint,
        kyber_pre_key_pub: JByteArray<'l>,
        kyber_pre_key_sig: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let o_aci = read_string(env, &own_aci)?;
            let r_aci = read_string(env, &recipient_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let pk_opt = read_opt_bytes(env, &pre_key_pub)?;
            let spk_pub = read_bytes(env, &signed_pre_key_pub)?;
            let spk_sig = read_bytes(env, &signed_pre_key_sig)?;
            let peer_id = read_bytes(env, &peer_identity_key)?;
            let k_pub = read_bytes(env, &kyber_pre_key_pub)?;
            let k_sig = read_bytes(env, &kyber_pre_key_sig)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let pre_key = pk_opt.as_deref().and_then(|bytes| {
                (pre_key_id >= 0).then(|| (u32::from_ne_bytes(pre_key_id.to_ne_bytes()), bytes))
            });
            let bundle = PreKeyBundleInput {
                registration_id: u32::from_ne_bytes(bundle_reg_id.to_ne_bytes()),
                pre_key,
                signed_pre_key_id: u32::from_ne_bytes(signed_pre_key_id.to_ne_bytes()),
                signed_pre_key_public: &spk_pub,
                signed_pre_key_signature: &spk_sig,
                identity_key: &peer_id,
                kyber_pre_key_id: u32::from_ne_bytes(kyber_pre_key_id.to_ne_bytes()),
                kyber_pre_key_public: &k_pub,
                kyber_pre_key_signature: &k_sig,
            };
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut session = JniSessionStore(&ctx);
            let mut identity = JniIdentityStore(&ctx);
            protocol_ops::run_process_pre_key_bundle(
                &o_aci,
                u32::from_ne_bytes(own_device_id.to_ne_bytes()),
                &r_aci,
                u32::from_ne_bytes(recipient_device_id.to_ne_bytes()),
                &bundle,
                &mut session,
                &mut identity,
            )?;
            Ok(Vec::new())
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Create a serialized `SenderKeyDistributionMessage`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeCreateSenderKeyDistribution -> jbyteArray;
    (
        _class: JClass<'l>,
        own_aci: JString<'l>,
        own_device_id: jint,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        distribution_id: JString<'l>,
    ) |env| {
        let res = (|| {
            let o_aci = read_string(env, &own_aci)?;
            let dist = read_string(env, &distribution_id)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut sender_key = JniSenderKeyStore(&ctx);
            protocol_ops::run_create_sender_key_distribution(
                &o_aci,
                u32::from_ne_bytes(own_device_id.to_ne_bytes()),
                &dist,
                &mut sender_key,
            )
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Process a peer's `SenderKeyDistributionMessage`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeProcessSenderKeyDistribution -> jbyteArray;
    (
        _class: JClass<'l>,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        sender_aci: JString<'l>,
        sender_device_id: jint,
        skdm_bytes: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let s_aci = read_string(env, &sender_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let skdm = read_bytes(env, &skdm_bytes)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut sender_key = JniSenderKeyStore(&ctx);
            protocol_ops::run_process_sender_key_distribution(
                &s_aci,
                u32::from_ne_bytes(sender_device_id.to_ne_bytes()),
                &skdm,
                &mut sender_key,
            )?;
            Ok(Vec::new())
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Encrypt a group message with our Sender Key.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeEncryptGroup -> jbyteArray;
    (
        _class: JClass<'l>,
        own_aci: JString<'l>,
        own_device_id: jint,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        distribution_id: JString<'l>,
        padded_plaintext: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let o_aci = read_string(env, &own_aci)?;
            let dist = read_string(env, &distribution_id)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let pt = read_bytes(env, &padded_plaintext)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut sender_key = JniSenderKeyStore(&ctx);
            let enc = protocol_ops::run_encrypt_group(
                &o_aci,
                u32::from_ne_bytes(own_device_id.to_ne_bytes()),
                &dist,
                &pt,
                &mut sender_key,
            )?;
            encode_encrypted(&enc)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Decrypt a group Sender Key ciphertext.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeDecryptGroup -> jbyteArray;
    (
        _class: JClass<'l>,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        sender_aci: JString<'l>,
        sender_device_id: jint,
        ciphertext: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let s_aci = read_string(env, &sender_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let ct = read_bytes(env, &ciphertext)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut sender_key = JniSenderKeyStore(&ctx);
            protocol_ops::run_decrypt_group(
                &s_aci,
                u32::from_ne_bytes(sender_device_id.to_ne_bytes()),
                &ct,
                &mut sender_key,
            )
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Encrypt a 1:1 message inside a Sealed Sender envelope.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeSealedSenderEncrypt -> jbyteArray;
    (
        _class: JClass<'l>,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        recipient_aci: JString<'l>,
        recipient_device_id: jint,
        padded_plaintext: JByteArray<'l>,
        sender_cert_bytes: JByteArray<'l>,
    ) |env| {
        let res = (|| {
            let r_aci = read_string(env, &recipient_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let pt = read_bytes(env, &padded_plaintext)?;
            let cert = read_bytes(env, &sender_cert_bytes)?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut session = JniSessionStore(&ctx);
            let mut identity = JniIdentityStore(&ctx);
            let enc = protocol_ops::run_sealed_sender_encrypt(
                &r_aci,
                u32::from_ne_bytes(recipient_device_id.to_ne_bytes()),
                &pt,
                &cert,
                &mut session,
                &mut identity,
            )?;
            encode_encrypted(&enc)
        })();
        finish_framed(env, res)
    }
}

jni_fn! {
    /// Decrypt a Sealed Sender envelope and validate its certificate against `trust_roots_encoded`.
    Java_com_vayunmathur_communicate_service_SignalCryptoNative_nativeSealedSenderDecrypt -> jbyteArray;
    (
        _class: JClass<'l>,
        own_aci: JString<'l>,
        own_device_id: jint,
        id_pub: JByteArray<'l>,
        id_priv: JByteArray<'l>,
        reg_id: jint,
        store_cb: JObject<'l>,
        ciphertext: JByteArray<'l>,
        trust_roots_encoded: JByteArray<'l>,
        timestamp_ms: jlong,
    ) |env| {
        let res = (|| {
            let o_aci = read_string(env, &own_aci)?;
            let ipub = read_bytes(env, &id_pub)?;
            let ipriv = read_bytes(env, &id_priv)?;
            let ct = read_bytes(env, &ciphertext)?;
            let roots_raw = read_bytes(env, &trust_roots_encoded)?;
            let roots = decode_bytes_list(&roots_raw)?;
            let ts = u64::try_from(timestamp_ms)
                .map_err(|_| SignalError::invalid_arg("negative timestamp"))?;
            let ikp = build_identity(&ipub, &ipriv)?;
            let ctx = JniStoreContext::new(
                env,
                &store_cb,
                ikp,
                u32::from_ne_bytes(reg_id.to_ne_bytes()),
            );
            let mut session = JniSessionStore(&ctx);
            let mut identity = JniIdentityStore(&ctx);
            let mut pre_key = JniPreKeyStore(&ctx);
            let signed_pre_key = JniSignedPreKeyStore(&ctx);
            let mut kyber_pre_key = JniKyberPreKeyStore(&ctx);
            let mut sender_key = JniSenderKeyStore(&ctx);
            let mut views = StoreViews {
                session: &mut session,
                identity: &mut identity,
                pre_key: &mut pre_key,
                signed_pre_key: &signed_pre_key,
                kyber_pre_key: &mut kyber_pre_key,
                sender_key: &mut sender_key,
            };
            let dec = map_store_result(
                &ctx,
                protocol_ops::run_sealed_sender_decrypt(
                    &o_aci,
                    u32::from_ne_bytes(own_device_id.to_ne_bytes()),
                    &ct,
                    &roots,
                    ts,
                    &mut views,
                ),
            )?;
            let mut out = Vec::with_capacity(
                12 + dec.padded_message.len() + dec.sender_uuid.len(),
            );
            push_len_bytes(&mut out, &dec.padded_message)?;
            push_len_bytes(&mut out, dec.sender_uuid.as_bytes())?;
            push_i32(
                &mut out,
                i32::from_ne_bytes(dec.sender_device_id.to_ne_bytes()),
            );
            Ok(out)
        })();
        finish_framed(env, res)
    }
}
