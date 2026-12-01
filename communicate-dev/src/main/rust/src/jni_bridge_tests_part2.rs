/// The `Java_*` wrappers themselves: same flows, through the exported
/// symbols Kotlin actually binds (including both sealed-sender class names
/// and the Signal PQXDH bundle entry, which delegates to the same inner).
#[test]
fn extern_wrappers_via_jni() {
    use jni::objects::JClass;
    type Un<'a> = EnvUnowned<'a>;
    fn un<'a>(env: &Env<'a>) -> Un<'a> {
        unsafe { EnvUnowned::from_raw(env.get_raw()) }
    }
    with_env(|env| {
        let cls = JClass::null();
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_generateKeyPair(
                un(&*env),
                cls,
            );
        let pair = read(&mut *env, raw);
        let (alice_priv, alice_pub) = (pair[..32].to_vec(), pair[32..].to_vec());
        let (bob_priv, bob_pub) = kp();
        let (spk_priv, spk_pub) = kp();
        let (opk_priv, opk_pub) = kp();
        let sig = crypto::sign(&bob_priv, &crypto::serialize_public(&spk_pub), &[0x66u8; 64]);

        let a = ba(&mut *env, &alice_priv);
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_publicFromPrivate(
                un(&*env),
                JClass::null(),
                a,
            );
        assert_eq!(read(&mut *env, raw), alice_pub);
        let (a1, b1) = (ba(&mut *env, &alice_priv), ba(&mut *env, &bob_pub));
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_x25519Agreement(
                un(&*env),
                JClass::null(),
                a1,
                b1,
            );
        assert_eq!(read(&mut *env, raw).len(), 32);
        let (s1, m1) = (ba(&mut *env, &alice_priv), ba(&mut *env, b"hi"));
        let raw = Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_sign(
            un(&*env),
            JClass::null(),
            s1,
            m1,
        );
        let sig_bytes = read(&mut *env, raw);
        let (p1, m2, sg) =
            (ba(&mut *env, &alice_pub), ba(&mut *env, b"hi"), ba(&mut *env, &sig_bytes));
        assert!(Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_verify(
            un(&*env),
            JClass::null(),
            p1,
            m2,
            sg
        ));
        let (p2, m3, sg2) =
            (ba(&mut *env, &alice_pub), ba(&mut *env, b"bye"), ba(&mut *env, &sig_bytes));
        assert!(!Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_verify(
            un(&*env),
            JClass::null(),
            p2,
            m3,
            sg2
        ));

        // Session establishment + conversation via the WhatsApp symbols.
        let (w1, w2, w3, w4, w5, w6) = (
            ba(&mut *env, &alice_priv),
            ba(&mut *env, &alice_pub),
            ba(&mut *env, &opk_pub),
            ba(&mut *env, &spk_pub),
            ba(&mut *env, &sig),
            ba(&mut *env, &bob_pub),
        );
        let raw = Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_processPreKeyBundle(
            un(&*env), JClass::null(), w1, w2, 9, 7, 11, w3, 3, w4, w5, w6,
        );
        let alice_sess = read(&mut *env, raw);
        let (e1, e2) = (ba(&mut *env, &alice_sess), ba(&mut *env, b"via wrappers"));
        let raw = Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_encrypt(
            un(&*env),
            JClass::null(),
            e1,
            e2,
        );
        let parts = read_elems(&mut *env, raw, 3);
        let alice_sess2 = parts[2].clone();
        let (d1, d2, d3, d4, d5) = (
            ba(&mut *env, &bob_priv),
            ba(&mut *env, &bob_pub),
            ba(&mut *env, &spk_priv),
            ba(&mut *env, &opk_priv),
            ba(&mut *env, &parts[1]),
        );
        let raw = Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_decryptPreKeyMessage(un(&*env), JClass::null(), d1, d2, d3, d4, d5);
        let bob_parts = read_elems(&mut *env, raw, 2);
        assert_eq!(bob_parts[0], b"via wrappers");
        let (e3, e4) = (ba(&mut *env, &bob_parts[1]), ba(&mut *env, b"reply"));
        let raw = Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_encrypt(
            un(&*env),
            JClass::null(),
            e3,
            e4,
        );
        let parts = read_elems(&mut *env, raw, 3);
        let (d6, d7) = (ba(&mut *env, &alice_sess2), ba(&mut *env, &parts[1]));
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_decryptMessage(
                un(&*env),
                JClass::null(),
                d6,
                d7,
            );
        assert_eq!(read_elems(&mut *env, raw, 2)[0], b"reply");

        // Group symbols.
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_createSenderKey(
                un(&*env),
                JClass::null(),
            );
        let gp = read_elems(&mut *env, raw, 2);
        let k1 = ba(&mut *env, &gp[1]);
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_processSenderKey(
                un(&*env),
                JClass::null(),
                k1,
            );
        let state_b = read(&mut *env, raw);
        let (g1, g2) = (ba(&mut *env, &gp[0]), ba(&mut *env, b"grp"));
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_encryptGroup(
                un(&*env),
                JClass::null(),
                g1,
                g2,
            );
        let ct = read_elems(&mut *env, raw, 2);
        let (g3, g4) = (ba(&mut *env, &state_b), ba(&mut *env, &ct[0]));
        let raw =
            Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_decryptGroup(
                un(&*env),
                JClass::null(),
                g3,
                g4,
            );
        assert_eq!(read_elems(&mut *env, raw, 2)[0], b"grp");

        // Sealed sender under both class names (empty ACI round-trips).
        for wa in [true, false] {
            let aci = env.new_string("").expect("string");
            let p = ba(&mut *env, b"sealed2");
            let raw = if wa {
                Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_sealedSenderEncrypt(un(&*env), JClass::null(), p, aci, 1)
            } else {
                Java_com_vayunmathur_communicate_data_signal_e2e_RustSignalCrypto_sealedSenderEncrypt(un(&*env), JClass::null(), p, aci, 1)
            };
            let sealed = read(&mut *env, raw);
            let c = ba(&mut *env, &sealed);
            let raw = if wa {
                Java_com_vayunmathur_communicate_data_whatsapp_e2e_RustWhatsAppCrypto_sealedSenderDecrypt(un(&*env), JClass::null(), c)
            } else {
                Java_com_vayunmathur_communicate_data_signal_e2e_RustSignalCrypto_sealedSenderDecrypt(un(&*env), JClass::null(), c)
            };
            assert_eq!(read(&mut *env, raw), b"sealed2");
        }

        // Signal bundle entry (Kyber args ignored by the stub) + replay guard.
        let (q1, q2, q3, q4, q5, q6) = (
            ba(&mut *env, &alice_priv),
            ba(&mut *env, &alice_pub),
            ba(&mut *env, &opk_pub),
            ba(&mut *env, &spk_pub),
            ba(&mut *env, &sig),
            ba(&mut *env, &bob_pub),
        );
        let (q7, q8, q9) = (ba(&mut *env, &[]), ba(&mut *env, &[]), ba(&mut *env, &[]));
        let raw =
            Java_com_vayunmathur_communicate_data_signal_e2e_RustSignalCrypto_processPreKeyBundle(
                un(&*env),
                JClass::null(),
                q1,
                q2,
                9,
                7,
                11,
                q3,
                3,
                q4,
                q5,
                q6,
                5,
                q7,
                q8,
                q9,
            );
        assert!(!raw.is_null());
        let bk = ba(&mut *env, b"base-key-wrapper-test");
        assert!(
            Java_com_vayunmathur_communicate_data_signal_e2e_RustSignalCrypto_markKyberPreKeyUsed(
                un(&*env),
                JClass::null(),
                4242,
                777,
                bk
            )
        );
        let bk2 = ba(&mut *env, b"base-key-wrapper-test");
        assert!(
            !Java_com_vayunmathur_communicate_data_signal_e2e_RustSignalCrypto_markKyberPreKeyUsed(
                un(&*env),
                JClass::null(),
                4242,
                777,
                bk2
            )
        );
        env.exception_clear();
    });
}

#[test]
fn sealed_sender_via_bridge() {
    with_env(|env| {
        // The stub binds the key to the ACI; `decrypt_any` is the empty-ACI
        // path, so the JNI round trip uses an empty ACI (see signal.rs).
        let aci = env.new_string("").expect("string");
        let p1 = ba(&mut *env, b"sealed hello");
        let raw = sealed_sender_encrypt_inner(&mut *env, p1, aci);
        let ct = read(&mut *env, raw);
        assert_ne!(ct, b"sealed hello");
        let c1 = ba(&mut *env, &ct);
        let raw = sealed_sender_decrypt_inner(&mut *env, c1);
        assert_eq!(read(&mut *env, raw), b"sealed hello");

        // An ACI-bound ciphertext must not open under the empty key.
        let aci2 = env.new_string("alice").expect("string");
        let p2 = ba(&mut *env, b"for alice only");
        let raw = sealed_sender_encrypt_inner(&mut *env, p2, aci2);
        let ct2 = read(&mut *env, raw);
        let c2 = ba(&mut *env, &ct2);
        assert!(sealed_sender_decrypt_inner(&mut *env, c2).is_null());
        assert_threw(&*env);

        let aci2 = env.new_string("x").expect("string");
        assert!(sealed_sender_encrypt_inner(&mut *env, JByteArray::null(), aci2).is_null());
        assert_threw(&*env);
        let g1 = ba(&mut *env, b"junk");
        assert!(sealed_sender_decrypt_inner(&mut *env, g1).is_null());
        assert_threw(&*env);
    });
}
