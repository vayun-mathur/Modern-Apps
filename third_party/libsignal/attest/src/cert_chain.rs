//
// Copyright 2022 Signal Messenger, LLC.
// SPDX-License-Identifier: AGPL-3.0-only
//

use std::time::SystemTime;

use der::oid::ObjectIdentifier;
use der::{Decode, Encode};
use p256::ecdsa::VerifyingKey;
use x509_cert::Certificate;
use x509_cert::crl::CertificateList;
use x509_cert::ext::pkix::{BasicConstraints, KeyUsage, KeyUsages};

use crate::dcap::ecdsa::verify_der_ecdsa_sha256;
use crate::error::ContextError;
use crate::expireable::Expireable;

pub(crate) const OID_ID_EC_PUBLIC_KEY: ObjectIdentifier =
    ObjectIdentifier::new_unwrap("1.2.840.10045.2.1");
pub(crate) const OID_SECP256R1: ObjectIdentifier =
    ObjectIdentifier::new_unwrap("1.2.840.10045.3.1.7");
pub(crate) const OID_ECDSA_WITH_SHA256: ObjectIdentifier =
    ObjectIdentifier::new_unwrap("1.2.840.10045.4.3.2");
const OID_BASIC_CONSTRAINTS: ObjectIdentifier = ObjectIdentifier::new_unwrap("2.5.29.19");
const OID_KEY_USAGE: ObjectIdentifier = ObjectIdentifier::new_unwrap("2.5.29.15");

pub(crate) struct CertChainErrorDomain;
pub(crate) type Error = ContextError<CertChainErrorDomain>;

type Result<T> = std::result::Result<T, Error>;

#[derive(Debug, Clone)]
pub(crate) struct TrustStore {
    trusted_certs: Vec<Certificate>,
    trusted_crls: Vec<CertificateList>,
    check_crls: bool,
    current_time: SystemTime,
}

impl TrustStore {
    pub fn new(
        trusted_certs: Vec<Certificate>,
        trusted_crls: Vec<CertificateList>,
        check_crls: bool,
        current_time: SystemTime,
    ) -> Self {
        Self {
            trusted_certs,
            trusted_crls,
            check_crls,
            current_time,
        }
    }
}

pub(crate) fn extract_p256_public_key(cert: &Certificate) -> Result<VerifyingKey> {
    let spki = cert.tbs_certificate().subject_public_key_info();
    if spki.algorithm.oid != OID_ID_EC_PUBLIC_KEY {
        return Err(Error::new(format!(
            "unsupported public key algorithm {}",
            spki.algorithm.oid
        )));
    }
    let curve_oid: ObjectIdentifier = spki
        .algorithm
        .parameters
        .as_ref()
        .ok_or_else(|| Error::new("missing EC curve parameter"))?
        .decode_as()
        .map_err(|e| Error::new(format!("invalid EC curve parameter: {e}")))?;
    if curve_oid != OID_SECP256R1 {
        return Err(Error::new(format!("unsupported EC curve {curve_oid}")));
    }
    VerifyingKey::from_sec1_bytes(spki.subject_public_key.raw_bytes())
        .map_err(|e| Error::new(format!("invalid P-256 public key: {e}")))
}

pub(crate) fn verify_cert_signature(cert: &Certificate, issuer_key: &VerifyingKey) -> bool {
    if cert.signature_algorithm().oid != OID_ECDSA_WITH_SHA256
        || cert.tbs_certificate().signature() != cert.signature_algorithm()
    {
        return false;
    }
    let Ok(tbs_der) = cert.tbs_certificate().to_der() else {
        return false;
    };
    verify_der_ecdsa_sha256(issuer_key, &tbs_der, cert.signature().raw_bytes())
}

pub(crate) fn verify_crl_signature(crl: &CertificateList, issuer_key: &VerifyingKey) -> bool {
    if crl.signature_algorithm.oid != OID_ECDSA_WITH_SHA256
        || crl.tbs_cert_list.signature != crl.signature_algorithm
    {
        return false;
    }
    let Ok(tbs_der) = crl.tbs_cert_list.to_der() else {
        return false;
    };
    verify_der_ecdsa_sha256(issuer_key, &tbs_der, crl.signature.raw_bytes())
}

fn ca_path_len(cert: &Certificate) -> Result<Option<u8>> {
    let extensions = cert
        .tbs_certificate()
        .extensions()
        .map(Vec::as_slice)
        .unwrap_or(&[]);
    let bc_ext = extensions
        .iter()
        .find(|ext| ext.extn_id == OID_BASIC_CONSTRAINTS)
        .ok_or_else(|| Error::new("CA certificate missing BasicConstraints extension"))?;
    let bc = BasicConstraints::from_der(bc_ext.extn_value.as_bytes())
        .map_err(|e| Error::new(format!("invalid BasicConstraints extension: {e}")))?;
    if !bc.ca {
        return Err(Error::new("issuer certificate is not a CA"));
    }
    Ok(bc.path_len_constraint)
}

fn allows_key_usage(cert: &Certificate, required: KeyUsages) -> bool {
    let extensions = cert
        .tbs_certificate()
        .extensions()
        .map(Vec::as_slice)
        .unwrap_or(&[]);
    let Some(ku_ext) = extensions.iter().find(|ext| ext.extn_id == OID_KEY_USAGE) else {
        return true;
    };
    let Ok(ku) = KeyUsage::from_der(ku_ext.extn_value.as_bytes()) else {
        return false;
    };
    ku.0.contains(required)
}

pub(crate) fn cert_issued_by(issuer: &Certificate, subject: &Certificate) -> bool {
    if issuer.tbs_certificate().subject() != subject.tbs_certificate().issuer() {
        return false;
    }
    if ca_path_len(issuer).is_err() {
        return false;
    }
    let Ok(issuer_key) = extract_p256_public_key(issuer) else {
        return false;
    };
    verify_cert_signature(subject, &issuer_key)
}

#[derive(Debug)]
pub(crate) struct CertChain {
    /// X509 certs ordered from leaf to root.
    /// Each cert should be issued by the next cert in the chain.
    certs: Vec<Certificate>,
}

impl CertChain {
    pub fn from_pem_data(mut data: &[u8]) -> Result<CertChain> {
        while let Some(&0) = data.last() {
            data = &data[..data.len() - 1];
        }
        let trimmed = data.trim_ascii();
        let certs = Certificate::load_pem_chain(trimmed)
            .map_err(|e| Error::new(format!("invalid PEM certificate chain: {e}")))?;
        Self::new(certs)
    }

    pub fn new(maybe_unsorted_certs: impl IntoIterator<Item = Certificate>) -> Result<CertChain> {
        let mut certs = Vec::from_iter(maybe_unsorted_certs);
        if certs.is_empty() {
            return Err(Error::new("empty chain"));
        }
        Self::sort(&mut certs)?;

        Ok(CertChain { certs })
    }

    pub fn leaf(&self) -> &Certificate {
        &self.certs[0]
    }

    pub fn leaf_pub_key(&self) -> Result<VerifyingKey> {
        extract_p256_public_key(self.leaf()).map_err(|e| e.context("leaf_pub_key"))
    }

    pub fn root(&self) -> &Certificate {
        self.certs.last().expect("certs must not be empty")
    }

    /// Validate that the leaf of this certificate chain is eventually rooted in
    /// a certificate in the provided trust store.
    pub fn validate_chain(&self, trust: &TrustStore, crls: &[&CertificateList]) -> Result<()> {
        if self.certs.is_empty() {
            return Err(Error::new("empty certificate chain"));
        }

        if !self.valid_at(trust.current_time) {
            return Err(Error::new("certificate chain is not valid at current time"));
        }

        let root = self.root();
        let root_der = root
            .to_der()
            .map_err(|e| Error::new(format!("failed to encode root cert: {e}")))?;
        let root_trusted = trust
            .trusted_certs
            .iter()
            .any(|tc| tc.to_der().ok().as_deref() == Some(root_der.as_slice()));
        if !root_trusted {
            return Err(Error::new("certificate chain root is not in trust store"));
        }

        let root_key = extract_p256_public_key(root)?;
        if !verify_cert_signature(root, &root_key) {
            #[cfg(not(fuzzing))]
            return Err(Error::new("root certificate self-signature invalid"));
        }

        for i in 0..(self.certs.len() - 1) {
            let subject = &self.certs[i];
            let issuer = &self.certs[i + 1];

            if issuer.tbs_certificate().subject() != subject.tbs_certificate().issuer() {
                return Err(Error::new("certificate issuer/subject mismatch"));
            }

            let path_len = ca_path_len(issuer)?;
            if let Some(max_len) = path_len
                && i > max_len as usize
            {
                return Err(Error::new("certificate chain exceeds pathLenConstraint"));
            }

            if !allows_key_usage(issuer, KeyUsages::KeyCertSign) {
                return Err(Error::new("issuer certificate lacks keyCertSign usage"));
            }

            let issuer_key = extract_p256_public_key(issuer)?;
            if !verify_cert_signature(subject, &issuer_key) {
                #[cfg(not(fuzzing))]
                return Err(Error::new("invalid certificate signature in chain"));
            }

            if trust.check_crls {
                if !allows_key_usage(issuer, KeyUsages::CRLSign) {
                    return Err(Error::new("issuer certificate lacks cRLSign usage"));
                }
                Self::check_revocation(subject, issuer, &issuer_key, trust, crls)?;
            }
        }

        Ok(())
    }

    fn check_revocation(
        subject: &Certificate,
        issuer: &Certificate,
        issuer_key: &VerifyingKey,
        trust: &TrustStore,
        extra_crls: &[&CertificateList],
    ) -> Result<()> {
        let mut matched_crl = None;
        for crl in trust
            .trusted_crls
            .iter()
            .chain(extra_crls.iter().copied())
        {
            if crl.tbs_cert_list.issuer != *issuer.tbs_certificate().subject() {
                continue;
            }
            if !verify_crl_signature(crl, issuer_key) {
                #[cfg(not(fuzzing))]
                continue;
            }
            matched_crl = Some(crl);
            break;
        }

        let crl = matched_crl
            .ok_or_else(|| Error::new("missing valid CRL for certificate issuer"))?;

        let this_update = crl.tbs_cert_list.this_update.to_system_time();
        let next_update = crl
            .tbs_cert_list
            .next_update
            .ok_or_else(|| Error::new("CRL missing nextUpdate"))?
            .to_system_time();

        if trust.current_time < this_update || trust.current_time >= next_update {
            return Err(Error::new("CRL is not valid at current time"));
        }

        if let Some(revoked_list) = &crl.tbs_cert_list.revoked_certificates {
            let subject_serial = subject.tbs_certificate().serial_number();
            if revoked_list
                .iter()
                .any(|entry| &entry.serial_number == subject_serial)
            {
                return Err(Error::new("certificate is revoked"));
            }
        }

        Ok(())
    }

    /// Sorts the certificates from leaf->root, failing
    /// if the chain has any missing or extra links.
    fn sort(certs: &mut [Certificate]) -> Result<()> {
        fn to_error() -> Error {
            Error::new("Invalid certificate chain")
        }

        // Move the root into the last position.
        let root_pos = certs
            .iter()
            .rposition(|c| cert_issued_by(c, c))
            .ok_or_else(to_error)?;
        let end_pos = certs.len() - 1;
        certs.swap(end_pos, root_pos);

        // Searches backwards so the common case where the chain is already ordered is linear.
        for curr in (1..certs.len()).rev() {
            let issuer = &certs[curr];
            let nxt_pos = certs[0..curr]
                .iter()
                .rposition(|c| cert_issued_by(issuer, c))
                .ok_or_else(to_error)?;
            certs.swap(curr - 1, nxt_pos);
        }
        Ok(())
    }
}

impl Expireable for CertChain {
    fn valid_at(&self, timestamp: SystemTime) -> bool {
        self.certs.iter().all(|cert| {
            let not_before = cert.tbs_certificate().validity().not_before.to_system_time();
            let not_after = cert.tbs_certificate().validity().not_after.to_system_time();
            not_before <= timestamp && timestamp <= not_after
        })
    }
}

#[cfg(test)]
/// Utilities for creating test certificates / crls
pub mod testutil {
    use std::str::FromStr;
    use std::time::{Duration, SystemTime};

    use der::asn1::{BitString, OctetString};
    use der::{Any, Encode};
    use p256::ecdsa::signature::Signer;
    use p256::ecdsa::{DerSignature, SigningKey};
    use rand_core::TryRngCore;
    use x509_cert::Certificate;
    use x509_cert::certificate::Version;
    use x509_cert::crl::{CertificateList, RevokedCert, TbsCertList};
    use x509_cert::ext::Extension;
    use x509_cert::ext::pkix::BasicConstraints;
    use x509_cert::name::Name;
    use x509_cert::serial_number::SerialNumber;
    use x509_cert::spki::{AlgorithmIdentifierOwned, SubjectPublicKeyInfoOwned};
    use x509_cert::time::{Time, Validity};

    use super::{
        CertChain, OID_BASIC_CONSTRAINTS, OID_ECDSA_WITH_SHA256, OID_ID_EC_PUBLIC_KEY,
        OID_SECP256R1,
    };

    fn random_signing_key() -> SigningKey {
        let mut bytes = [0u8; 32];
        loop {
            rand_core::OsRng.try_fill_bytes(&mut bytes).unwrap();
            if let Ok(sk) = SigningKey::from_bytes(&bytes.into()) {
                return sk;
            }
        }
    }

    fn ecdsa_sha256_alg() -> AlgorithmIdentifierOwned {
        AlgorithmIdentifierOwned {
            oid: OID_ECDSA_WITH_SHA256,
            parameters: None,
        }
    }

    fn p256_spki(sk: &SigningKey) -> SubjectPublicKeyInfoOwned {
        let vk = sk.verifying_key();
        let point = vk.to_sec1_point(false);
        let params = Any::encode_from(&OID_SECP256R1).unwrap();
        SubjectPublicKeyInfoOwned {
            algorithm: AlgorithmIdentifierOwned {
                oid: OID_ID_EC_PUBLIC_KEY,
                parameters: Some(params),
            },
            subject_public_key: BitString::from_bytes(point.as_bytes()).unwrap(),
        }
    }

    fn time_days_from_now(days: u64) -> Time {
        let st = SystemTime::now() + Duration::from_secs(days * 86_400);
        Time::try_from(st).unwrap()
    }

    impl CertChain {
        pub(crate) fn from_certs(certs: Vec<Certificate>) -> CertChain {
            CertChain { certs }
        }
    }

    pub(crate) fn serial_number() -> SerialNumber {
        let mut bytes = [0u8; 16];
        rand_core::OsRng.try_fill_bytes(&mut bytes).unwrap();
        bytes[0] &= 0x7f;
        bytes[0] |= 0x01;
        SerialNumber::new(&bytes).unwrap()
    }

    #[derive(Clone)]
    pub(crate) struct TestCert {
        pub signing_key: SigningKey,
        pub x509: Certificate,
    }

    impl TestCert {
        /// Create a self-issued X509/key pair
        pub fn self_issued(cn: &str) -> TestCert {
            Self::new(None, cn)
        }

        /// Create an X509/key pair signed by this certificate
        pub fn issue(&self, cn: &str) -> TestCert {
            Self::new(Some(self), cn)
        }

        /// Creates a test x509/key pair, self-signed if no issuer.
        pub fn new(issuer: Option<&TestCert>, cn: &str) -> TestCert {
            let signing_key = random_signing_key();
            let subject = Name::from_str(&format!("CN={cn}")).unwrap();
            let issuer_name = issuer
                .map(|c| c.x509.tbs_certificate().subject().clone())
                .unwrap_or_else(|| subject.clone());

            let bc = BasicConstraints {
                ca: true,
                path_len_constraint: None,
            };
            let bc_ext = Extension {
                extn_id: OID_BASIC_CONSTRAINTS,
                critical: true,
                extn_value: OctetString::new(bc.to_der().unwrap()).unwrap(),
            };

            let now = SystemTime::now() - Duration::from_secs(60);
            let validity = Validity::new(Time::try_from(now).unwrap(), time_days_from_now(365));

            #[derive(der::Sequence)]
            struct RawTbs {
                #[asn1(context_specific = "0", default = "default_v3")]
                version: Version,
                serial_number: SerialNumber,
                signature: AlgorithmIdentifierOwned,
                issuer: Name,
                validity: Validity,
                subject: Name,
                subject_public_key_info: SubjectPublicKeyInfoOwned,
                #[asn1(context_specific = "3", tag_mode = "EXPLICIT", optional = "true")]
                extensions: Option<Vec<Extension>>,
            }
            fn default_v3() -> Version {
                Version::V1
            }

            let raw_tbs = RawTbs {
                version: Version::V3,
                serial_number: serial_number(),
                signature: ecdsa_sha256_alg(),
                issuer: issuer_name,
                validity,
                subject,
                subject_public_key_info: p256_spki(&signing_key),
                extensions: Some(vec![bc_ext]),
            };

            let signer = issuer.map(|c| &c.signing_key).unwrap_or(&signing_key);
            let tbs_der = raw_tbs.to_der().unwrap();
            let sig: DerSignature = signer.sign(&tbs_der);

            #[derive(der::Sequence)]
            struct RawCert {
                tbs: RawTbs,
                alg: AlgorithmIdentifierOwned,
                sig: BitString,
            }
            let cert_der = RawCert {
                tbs: raw_tbs,
                alg: ecdsa_sha256_alg(),
                sig: BitString::from_bytes(sig.as_bytes()).unwrap(),
            }
            .to_der()
            .unwrap();
            let x509 = der::Decode::from_der(&cert_der).unwrap();

            TestCert { signing_key, x509 }
        }

        pub fn empty_crl(&self) -> CertificateList {
            self.crl(&[])
        }

        pub fn crl(&self, revoked: &[SerialNumber]) -> CertificateList {
            let now = SystemTime::now() - Duration::from_secs(60);
            let revoked_certs = if revoked.is_empty() {
                None
            } else {
                Some(
                    revoked
                        .iter()
                        .map(|sn| RevokedCert {
                            serial_number: sn.clone(),
                            revocation_date: Time::try_from(now).unwrap(),
                            crl_entry_extensions: None,
                        })
                        .collect(),
                )
            };

            let tbs = TbsCertList {
                version: Version::V2,
                signature: ecdsa_sha256_alg(),
                issuer: self.x509.tbs_certificate().subject().clone(),
                this_update: Time::try_from(now).unwrap(),
                next_update: Some(time_days_from_now(30)),
                revoked_certificates: revoked_certs,
                crl_extensions: None,
            };

            let tbs_der = tbs.to_der().unwrap();
            let sig: DerSignature = self.signing_key.sign(&tbs_der);

            CertificateList {
                tbs_cert_list: tbs,
                signature_algorithm: ecdsa_sha256_alg(),
                signature: BitString::from_bytes(sig.as_bytes()).unwrap(),
            }
        }

        /// Create a chain of test certificates issued by this certificate
        pub fn issue_chain(&self, len: usize) -> Vec<TestCert> {
            let mut vs = Vec::new();
            vs.push(self.clone());
            for i in 0..len {
                vs.push(vs.last().unwrap().issue(&i.to_string()));
            }
            vs.reverse();
            vs
        }

        /// Create a chain of test certificates with a self-signed root
        ///
        /// Ordered from leaf to root
        pub fn chain(len: usize) -> Vec<TestCert> {
            let mut vs = Vec::new();
            for i in 0..len {
                vs.push(TestCert::new(vs.last(), &i.to_string()))
            }
            vs.reverse();
            vs
        }
    }

    /// Creates a certificate chain of the specified length
    pub(crate) fn chain(len: usize) -> Vec<Certificate> {
        TestCert::chain(len).into_iter().map(|p| p.x509).collect()
    }

    pub(crate) fn cert_chain(len: usize) -> CertChain {
        CertChain { certs: chain(len) }
    }
}

#[cfg(test)]
mod test {
    use assert_matches::assert_matches;

    use super::testutil::*;
    use super::*;

    fn names(certs: &[Certificate]) -> Vec<String> {
        certs
            .iter()
            .map(|c| c.tbs_certificate().subject().to_string())
            .collect()
    }

    #[test]
    fn sort_reversed() {
        let mut chain = chain(5);
        let expected = names(&chain);

        chain.reverse();
        CertChain::sort(&mut chain).expect("Chain should be valid");
        assert_eq!(expected, names(&chain));
    }

    #[test]
    fn sort_ordered() {
        let mut chain = chain(5);
        let expected = names(&chain);

        CertChain::sort(&mut chain).expect("Chain should be valid");
        assert_eq!(expected, names(&chain));
    }

    #[test]
    fn sort_unordered() {
        let mut chain = chain(5);
        let expected = names(&chain);
        chain.swap(4, 2);
        chain.swap(0, 3);
        CertChain::sort(&mut chain).expect("Chain should be valid");
        assert_eq!(expected, names(&chain));
    }

    #[test]
    fn sort_small() {
        let mut chain = chain(2);
        let expected = names(&chain);
        chain.reverse();

        CertChain::sort(&mut chain).expect("Chain should be valid");
        assert_eq!(expected, names(&chain));
    }

    #[test]
    fn sort_singleton() {
        let mut chain = chain(1);
        let expected = names(&chain);
        CertChain::sort(&mut chain).expect("Chain should be valid");
        assert_eq!(expected, names(&chain));
    }

    fn trust_store(root: &Certificate, crl: Option<&CertificateList>) -> TrustStore {
        let (crls, check_crls) = match crl {
            Some(c) => (vec![c.clone()], true),
            None => (Vec::new(), false),
        };
        TrustStore::new(vec![root.clone()], crls, check_crls, SystemTime::now())
    }

    #[test]
    fn validate_valid_chain() {
        let cert_chain = CertChain { certs: chain(4) };
        let trust = trust_store(cert_chain.root(), None);
        cert_chain
            .validate_chain(&trust, &[])
            .expect("should validate");
    }

    #[test]
    fn validate_invalid_chain() {
        let mut c = chain(4);
        let trust = trust_store(c.last().unwrap(), None);
        c.remove(2); // delete an intermediate certificate
        let cert_chain = CertChain { certs: c };
        assert!(cert_chain.validate_chain(&trust, &[]).is_err())
    }

    #[test]
    fn validate_revoked_from_root() {
        let c = TestCert::chain(3);
        let root_crl = c
            .last()
            .unwrap()
            .crl(&[c[1].x509.tbs_certificate().serial_number().clone()]);
        let intermediate_crl = c[1].empty_crl();
        let trust = trust_store(&c.last().unwrap().x509, Some(&root_crl));
        let cert_chain = CertChain {
            certs: c.into_iter().map(|p| p.x509).collect(),
        };
        assert!(
            cert_chain
                .validate_chain(&trust, &[&intermediate_crl])
                .is_err()
        )
    }

    #[test]
    fn validate_revoked_from_intermediate() {
        let c = TestCert::chain(3);
        let root_crl = c.last().unwrap().empty_crl();
        let intermediate_crl = c[1].crl(&[c[0].x509.tbs_certificate().serial_number().clone()]);
        let trust = trust_store(&c.last().unwrap().x509, Some(&root_crl));
        let cert_chain = CertChain {
            certs: c.into_iter().map(|p| p.x509).collect(),
        };
        assert!(
            cert_chain
                .validate_chain(&trust, &[&intermediate_crl])
                .is_err()
        )
    }

    #[test]
    fn validate_other_revoked() {
        let c = TestCert::chain(3);
        let root_crl = c.last().unwrap().crl(&[serial_number()]);
        let intermediate_crl = c[1].crl(&[serial_number()]);
        let trust = trust_store(&c.last().unwrap().x509, Some(&root_crl));
        let cert_chain = CertChain {
            certs: c.into_iter().map(|p| p.x509).collect(),
        };
        cert_chain
            .validate_chain(&trust, &[&intermediate_crl])
            .expect("should validate");
    }

    #[test]
    fn validate_no_revoked() {
        let c = TestCert::chain(3);
        let root_crl = c.last().unwrap().empty_crl();
        let intermediate_crl = c[1].empty_crl();
        let trust = trust_store(&c.last().unwrap().x509, Some(&root_crl));
        let cert_chain = CertChain {
            certs: c.into_iter().map(|p| p.x509).collect(),
        };
        cert_chain
            .validate_chain(&trust, &[&intermediate_crl])
            .expect("should validate");
    }

    #[test]
    fn new_chain_from_unsorted_certs() {
        let mut certs = chain(5);
        let expected = names(&certs);
        certs.swap(4, 2);
        certs.swap(0, 3);
        assert_matches!(CertChain::new(certs), Ok(CertChain { certs: actual }) => {
            assert_eq!(names(&actual), expected);
        });
    }
}
