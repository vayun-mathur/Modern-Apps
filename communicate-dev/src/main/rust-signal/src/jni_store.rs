//! Safe (`#![forbid(unsafe_code)]`) JNI callback adapter bridging `libsignal-protocol`'s
//! store traits to Kotlin's `SignalStoreCallback` (backed by `RoomRawProtocolStore`).

use std::cell::{Cell, RefCell};

use async_trait::async_trait;
use jni::objects::{JByteArray, JObject, JValue};
use jni::{jni_sig, jni_str, Env};
use libsignal_protocol::{
    Direction, GenericSignedPreKey as _, IdentityChange, IdentityKey, IdentityKeyPair,
    IdentityKeyStore, KyberPreKeyId, KyberPreKeyRecord, KyberPreKeyStore, PreKeyId, PreKeyRecord,
    PreKeyStore, ProtocolAddress, PublicKey, SenderKeyRecord, SenderKeyStore, SessionRecord,
    SessionStore, SignalProtocolError, SignedPreKeyId, SignedPreKeyRecord, SignedPreKeyStore,
};
use uuid::Uuid;

/// Unwind-safe error wrapper for JNI store callback failures.
#[derive(Debug)]
struct CallbackErr(String);

impl std::fmt::Display for CallbackErr {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for CallbackErr {}

/// Return code from Kotlin `SignalStoreCallback.markKyberPreKeyUsed`: replayed base key.
const MARK_KYBER_REUSED: i32 = 1;

/// Shared single-thread JNI context borrowed by all six store views during one protocol call.
pub(crate) struct JniStoreContext<'a, 'l> {
    env: RefCell<&'a mut Env<'l>>,
    callback: &'a JObject<'l>,
    identity: IdentityKeyPair,
    registration_id: u32,
    reused_base_key: Cell<bool>,
}

impl<'a, 'l> JniStoreContext<'a, 'l> {
    pub(crate) fn new(
        env: &'a mut Env<'l>,
        callback: &'a JObject<'l>,
        identity: IdentityKeyPair,
        registration_id: u32,
    ) -> Self {
        Self {
            env: RefCell::new(env),
            callback,
            identity,
            registration_id,
            reused_base_key: Cell::new(false),
        }
    }

    pub(crate) fn took_reused_base_key(&self) -> bool {
        self.reused_base_key.get()
    }

    fn with_env<T>(
        &self,
        f: impl FnOnce(&mut Env<'l>, &JObject<'l>) -> jni::errors::Result<T>,
    ) -> Result<T, SignalProtocolError> {
        let mut guard = self.env.try_borrow_mut().map_err(|_| {
            SignalProtocolError::ApplicationCallbackError(
                "jni_store",
                Box::new(CallbackErr("re-entrant JNI store borrow".to_owned())),
            )
        })?;
        match f(&mut guard, self.callback) {
            Ok(v) => Ok(v),
            Err(e) => {
                guard.exception_clear();
                Err(SignalProtocolError::ApplicationCallbackError(
                    "jni_store",
                    Box::new(CallbackErr(e.to_string())),
                ))
            }
        }
    }

    fn obj_to_opt_bytes(
        env: &mut Env<'l>,
        obj: JObject<'l>,
    ) -> jni::errors::Result<Option<Vec<u8>>> {
        if obj.is_null() {
            return Ok(None);
        }
        let arr = env.cast_local::<JByteArray<'_>>(obj)?;
        Ok(Some(env.convert_byte_array(&arr)?))
    }
}

pub(crate) struct JniIdentityStore<'ctx, 'a, 'l>(pub(crate) &'ctx JniStoreContext<'a, 'l>);
pub(crate) struct JniSessionStore<'ctx, 'a, 'l>(pub(crate) &'ctx JniStoreContext<'a, 'l>);
pub(crate) struct JniPreKeyStore<'ctx, 'a, 'l>(pub(crate) &'ctx JniStoreContext<'a, 'l>);
pub(crate) struct JniSignedPreKeyStore<'ctx, 'a, 'l>(pub(crate) &'ctx JniStoreContext<'a, 'l>);
pub(crate) struct JniKyberPreKeyStore<'ctx, 'a, 'l>(pub(crate) &'ctx JniStoreContext<'a, 'l>);
pub(crate) struct JniSenderKeyStore<'ctx, 'a, 'l>(pub(crate) &'ctx JniStoreContext<'a, 'l>);

fn u32_to_jint(v: u32) -> i32 {
    i32::from_ne_bytes(v.to_ne_bytes())
}

#[async_trait(?Send)]
impl IdentityKeyStore for JniIdentityStore<'_, '_, '_> {
    async fn get_identity_key_pair(&self) -> Result<IdentityKeyPair, SignalProtocolError> {
        Ok(self.0.identity)
    }

    async fn get_local_registration_id(&self) -> Result<u32, SignalProtocolError> {
        Ok(self.0.registration_id)
    }

    async fn save_identity(
        &mut self,
        address: &ProtocolAddress,
        identity: &IdentityKey,
    ) -> Result<IdentityChange, SignalProtocolError> {
        let key_bytes = identity.serialize();
        let changed = self.0.with_env(|env, cb| {
            let jname = env.new_string(address.name())?;
            let jkey = env.byte_array_from_slice(&key_bytes)?;
            let res = env.call_method(
                cb,
                jni_str!("saveIdentity"),
                jni_sig!("(Ljava/lang/String;[B)Z"),
                &[JValue::Object(&jname), JValue::Object(&jkey)],
            )?;
            res.z()
        })?;
        Ok(IdentityChange::from_changed(changed))
    }

    async fn is_trusted_identity(
        &self,
        address: &ProtocolAddress,
        identity: &IdentityKey,
        direction: Direction,
    ) -> Result<bool, SignalProtocolError> {
        let key_bytes = identity.serialize();
        let is_sending = direction == Direction::Sending;
        self.0.with_env(|env, cb| {
            let jname = env.new_string(address.name())?;
            let jkey = env.byte_array_from_slice(&key_bytes)?;
            let res = env.call_method(
                cb,
                jni_str!("isTrustedIdentity"),
                jni_sig!("(Ljava/lang/String;[BZ)Z"),
                &[JValue::Object(&jname), JValue::Object(&jkey), JValue::Bool(is_sending)],
            )?;
            res.z()
        })
    }

    async fn get_identity(
        &self,
        address: &ProtocolAddress,
    ) -> Result<Option<IdentityKey>, SignalProtocolError> {
        let bytes = self.0.with_env(|env, cb| {
            let jname = env.new_string(address.name())?;
            let res = env.call_method(
                cb,
                jni_str!("getIdentity"),
                jni_sig!("(Ljava/lang/String;)[B"),
                &[JValue::Object(&jname)],
            )?;
            JniStoreContext::obj_to_opt_bytes(env, res.l()?)
        })?;
        bytes.map(|b| IdentityKey::decode(&b)).transpose()
    }
}

#[async_trait(?Send)]
impl SessionStore for JniSessionStore<'_, '_, '_> {
    async fn load_session(
        &self,
        address: &ProtocolAddress,
    ) -> Result<Option<SessionRecord>, SignalProtocolError> {
        let device_id = i32::from(u8::from(address.device_id()));
        let bytes = self.0.with_env(|env, cb| {
            let jname = env.new_string(address.name())?;
            let res = env.call_method(
                cb,
                jni_str!("loadSession"),
                jni_sig!("(Ljava/lang/String;I)[B"),
                &[JValue::Object(&jname), JValue::Int(device_id)],
            )?;
            JniStoreContext::obj_to_opt_bytes(env, res.l()?)
        })?;
        match bytes {
            Some(b) if !b.is_empty() => Ok(Some(SessionRecord::deserialize(&b)?)),
            _ => Ok(None),
        }
    }

    async fn store_session(
        &mut self,
        address: &ProtocolAddress,
        record: &SessionRecord,
    ) -> Result<(), SignalProtocolError> {
        let device_id = i32::from(u8::from(address.device_id()));
        let bytes = record.serialize()?;
        self.0.with_env(|env, cb| {
            let jname = env.new_string(address.name())?;
            let jrec = env.byte_array_from_slice(&bytes)?;
            let _ = env.call_method(
                cb,
                jni_str!("storeSession"),
                jni_sig!("(Ljava/lang/String;I[B)V"),
                &[JValue::Object(&jname), JValue::Int(device_id), JValue::Object(&jrec)],
            )?;
            Ok(())
        })
    }
}

#[async_trait(?Send)]
impl PreKeyStore for JniPreKeyStore<'_, '_, '_> {
    async fn get_pre_key(&self, prekey_id: PreKeyId) -> Result<PreKeyRecord, SignalProtocolError> {
        let id = u32_to_jint(u32::from(prekey_id));
        let bytes = self.0.with_env(|env, cb| {
            let res =
                env.call_method(cb, jni_str!("loadPreKey"), jni_sig!("(I)[B"), &[JValue::Int(id)])?;
            JniStoreContext::obj_to_opt_bytes(env, res.l()?)
        })?;
        let data = bytes.ok_or(SignalProtocolError::InvalidPreKeyId)?;
        PreKeyRecord::deserialize(&data).map_err(|_| SignalProtocolError::InvalidPreKeyId)
    }

    async fn save_pre_key(
        &mut self,
        prekey_id: PreKeyId,
        record: &PreKeyRecord,
    ) -> Result<(), SignalProtocolError> {
        let id = u32_to_jint(u32::from(prekey_id));
        let bytes = record.serialize()?;
        self.0.with_env(|env, cb| {
            let jrec = env.byte_array_from_slice(&bytes)?;
            let _ = env.call_method(
                cb,
                jni_str!("storePreKey"),
                jni_sig!("(I[B)V"),
                &[JValue::Int(id), JValue::Object(&jrec)],
            )?;
            Ok(())
        })
    }

    async fn remove_pre_key(&mut self, prekey_id: PreKeyId) -> Result<(), SignalProtocolError> {
        let id = u32_to_jint(u32::from(prekey_id));
        self.0.with_env(|env, cb| {
            let _ = env.call_method(
                cb,
                jni_str!("removePreKey"),
                jni_sig!("(I)V"),
                &[JValue::Int(id)],
            )?;
            Ok(())
        })
    }
}

#[async_trait(?Send)]
impl SignedPreKeyStore for JniSignedPreKeyStore<'_, '_, '_> {
    async fn get_signed_pre_key(
        &self,
        signed_prekey_id: SignedPreKeyId,
    ) -> Result<SignedPreKeyRecord, SignalProtocolError> {
        let id = u32_to_jint(u32::from(signed_prekey_id));
        let bytes = self.0.with_env(|env, cb| {
            let res = env.call_method(
                cb,
                jni_str!("loadSignedPreKey"),
                jni_sig!("(I)[B"),
                &[JValue::Int(id)],
            )?;
            JniStoreContext::obj_to_opt_bytes(env, res.l()?)
        })?;
        let data = bytes.ok_or(SignalProtocolError::InvalidSignedPreKeyId)?;
        SignedPreKeyRecord::deserialize(&data)
            .map_err(|_| SignalProtocolError::InvalidSignedPreKeyId)
    }

    async fn save_signed_pre_key(
        &mut self,
        signed_prekey_id: SignedPreKeyId,
        record: &SignedPreKeyRecord,
    ) -> Result<(), SignalProtocolError> {
        let id = u32_to_jint(u32::from(signed_prekey_id));
        let bytes = record.serialize()?;
        self.0.with_env(|env, cb| {
            let jrec = env.byte_array_from_slice(&bytes)?;
            let _ = env.call_method(
                cb,
                jni_str!("storeSignedPreKey"),
                jni_sig!("(I[B)V"),
                &[JValue::Int(id), JValue::Object(&jrec)],
            )?;
            Ok(())
        })
    }
}

#[async_trait(?Send)]
impl KyberPreKeyStore for JniKyberPreKeyStore<'_, '_, '_> {
    async fn get_kyber_pre_key(
        &self,
        kyber_prekey_id: KyberPreKeyId,
    ) -> Result<KyberPreKeyRecord, SignalProtocolError> {
        let id = u32_to_jint(u32::from(kyber_prekey_id));
        let bytes = self.0.with_env(|env, cb| {
            let res = env.call_method(
                cb,
                jni_str!("loadKyberPreKey"),
                jni_sig!("(I)[B"),
                &[JValue::Int(id)],
            )?;
            JniStoreContext::obj_to_opt_bytes(env, res.l()?)
        })?;
        let data = bytes.ok_or(SignalProtocolError::InvalidKyberPreKeyId)?;
        KyberPreKeyRecord::deserialize(&data).map_err(|_| SignalProtocolError::InvalidKyberPreKeyId)
    }

    async fn save_kyber_pre_key(
        &mut self,
        kyber_prekey_id: KyberPreKeyId,
        record: &KyberPreKeyRecord,
    ) -> Result<(), SignalProtocolError> {
        let id = u32_to_jint(u32::from(kyber_prekey_id));
        let bytes = record.serialize()?;
        self.0.with_env(|env, cb| {
            let jrec = env.byte_array_from_slice(&bytes)?;
            let _ = env.call_method(
                cb,
                jni_str!("storeKyberPreKey"),
                jni_sig!("(I[B)V"),
                &[JValue::Int(id), JValue::Object(&jrec)],
            )?;
            Ok(())
        })
    }

    async fn mark_kyber_pre_key_used(
        &mut self,
        kyber_prekey_id: KyberPreKeyId,
        ec_prekey_id: SignedPreKeyId,
        base_key: &PublicKey,
    ) -> Result<(), SignalProtocolError> {
        let kid = u32_to_jint(u32::from(kyber_prekey_id));
        let sid = u32_to_jint(u32::from(ec_prekey_id));
        let base_bytes = base_key.serialize();
        let rc = self.0.with_env(|env, cb| {
            let jbase = env.byte_array_from_slice(&base_bytes)?;
            let res = env.call_method(
                cb,
                jni_str!("markKyberPreKeyUsed"),
                jni_sig!("(II[B)I"),
                &[JValue::Int(kid), JValue::Int(sid), JValue::Object(&jbase)],
            )?;
            res.i()
        })?;
        if rc == MARK_KYBER_REUSED {
            self.0.reused_base_key.set(true);
            return Err(SignalProtocolError::InvalidArgument(
                "reused Kyber last-resort base key".to_owned(),
            ));
        }
        if rc != 0 {
            return Err(SignalProtocolError::ApplicationCallbackError(
                "markKyberPreKeyUsed",
                Box::new(CallbackErr(format!("callback failed with rc={rc}"))),
            ));
        }
        Ok(())
    }
}

#[async_trait(?Send)]
impl SenderKeyStore for JniSenderKeyStore<'_, '_, '_> {
    async fn store_sender_key(
        &mut self,
        sender: &ProtocolAddress,
        distribution_id: Uuid,
        record: &SenderKeyRecord,
    ) -> Result<(), SignalProtocolError> {
        let device_id = i32::from(u8::from(sender.device_id()));
        let dist = distribution_id.to_string();
        let bytes = record.serialize()?;
        self.0.with_env(|env, cb| {
            let jname = env.new_string(sender.name())?;
            let jdist = env.new_string(&dist)?;
            let jrec = env.byte_array_from_slice(&bytes)?;
            let _ = env.call_method(
                cb,
                jni_str!("storeSenderKey"),
                jni_sig!("(Ljava/lang/String;ILjava/lang/String;[B)V"),
                &[
                    JValue::Object(&jname),
                    JValue::Int(device_id),
                    JValue::Object(&jdist),
                    JValue::Object(&jrec),
                ],
            )?;
            Ok(())
        })
    }

    async fn load_sender_key(
        &mut self,
        sender: &ProtocolAddress,
        distribution_id: Uuid,
    ) -> Result<Option<SenderKeyRecord>, SignalProtocolError> {
        let device_id = i32::from(u8::from(sender.device_id()));
        let dist = distribution_id.to_string();
        let bytes = self.0.with_env(|env, cb| {
            let jname = env.new_string(sender.name())?;
            let jdist = env.new_string(&dist)?;
            let res = env.call_method(
                cb,
                jni_str!("loadSenderKey"),
                jni_sig!("(Ljava/lang/String;ILjava/lang/String;)[B"),
                &[JValue::Object(&jname), JValue::Int(device_id), JValue::Object(&jdist)],
            )?;
            JniStoreContext::obj_to_opt_bytes(env, res.l()?)
        })?;
        match bytes {
            Some(b) if !b.is_empty() => Ok(Some(SenderKeyRecord::deserialize(&b)?)),
            _ => Ok(None),
        }
    }
}
