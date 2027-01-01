//
// Copyright 2022 Signal Messenger, LLC.
// SPDX-License-Identifier: AGPL-3.0-only
//

//! Test-only builders for evidence/endorsements signed by testing certificates.

use std::time::SystemTime;

use chrono::Utc;
use p256::ecdsa::signature::Signer;
use p256::ecdsa::{Signature, SigningKey, VerifyingKey};
use rand_core::TryRngCore;
use sha2::Digest;
use x509_cert::serial_number::SerialNumber;

use crate::cert_chain::CertChain;
use crate::cert_chain::testutil::TestCert;
use crate::constants::SGX_TCB_EVALUATION_DATA_NUMBER_MIN;
use crate::dcap::ecdsa::EcdsaSigned;
use crate::dcap::endorsements::SgxEndorsements;
use crate::dcap::evidence::Evidence;
use crate::dcap::revocation_list::RevocationList;
use crate::dcap::{Attestation, attest_impl};

const EVIDENCE_BYTES: &[u8] = include_bytes!("../../tests/data/dcap.evidence");
const ENDORSEMENT_BYTES: &[u8] = include_bytes!("../../tests/data/dcap.endorsements");

fn random_signing_key() -> SigningKey {
    let mut bytes = [0u8; 32];
    loop {
        rand_core::OsRng.try_fill_bytes(&mut bytes).unwrap();
        if let Ok(sk) = SigningKey::from_bytes(&bytes.into()) {
            return sk;
        }
    }
}

pub(crate) struct SigningInfo {
    pub root: TestCert,
    pub pck_chain: Vec<TestCert>,
    pub pck_issuer_crl_chain: Vec<TestCert>,
    pub tcb_issuer_chain: Vec<TestCert>,
    pub qe_id_issuer_chain: Vec<TestCert>,
    pub attest_key: SigningKey,
    pub root_revoked: Vec<SerialNumber>,
    pub pck_revoked: Vec<SerialNumber>,
}

impl SigningInfo {
    pub fn revoke_from_root(&mut self, revoked: SerialNumber) {
        self.root_revoked.push(revoked);
    }

    pub fn revoke_from_pck(&mut self, revoked: SerialNumber) {
        self.pck_revoked.push(revoked);
    }

    fn crl(cert: &TestCert, revoked: &[SerialNumber]) -> RevocationList {
        RevocationList::from_crl(cert.crl(revoked))
    }

    fn root_crl(&self) -> RevocationList {
        Self::crl(&self.root, &self.root_revoked)
    }

    fn pck_crl(&self) -> RevocationList {
        Self::crl(&self.pck_issuer_crl_chain[0], &self.pck_revoked)
    }

    fn serialize_attest_public_key(&self) -> [u8; 64] {
        let vk = self.attest_key.verifying_key();
        let point = vk.to_sec1_point(false);
        let bytes = point.as_bytes();
        assert_eq!(bytes.len(), 65);
        let mut res = [0u8; 64];
        res.copy_from_slice(&bytes[1..65]);
        res
    }
}

impl Default for SigningInfo {
    fn default() -> Self {
        let root = TestCert::self_issued("root");
        let pck_chain = root.issue_chain(2);
        assert_eq!(pck_chain.len(), 3);

        // should be the root and the pck intermediate cert
        let pck_issuer_crl_chain = vec![pck_chain[1].clone(), root.clone()];

        // in intel collateral, these are the same, but they could theoretically be different
        let tcb_issuer_chain = root.issue_chain(1);
        let qe_id_issuer_chain = root.issue_chain(1);

        let attest_key = random_signing_key();

        Self {
            root,
            pck_chain,
            pck_issuer_crl_chain,
            tcb_issuer_chain,
            qe_id_issuer_chain,
            attest_key,
            root_revoked: Vec::new(),
            pck_revoked: Vec::new(),
        }
    }
}

pub(crate) struct FakeAttestation {
    pub root_key: VerifyingKey,
    pub evidence: Evidence<'static>,
    pub endorsements: SgxEndorsements,
}

impl FakeAttestation {
    pub fn builder() -> FakeAttestationBuilder {
        let uevidence = Evidence::try_from(EVIDENCE_BYTES).unwrap();
        let mut uendorsements = SgxEndorsements::try_from(ENDORSEMENT_BYTES).unwrap();
        let signing_info = SigningInfo::default();
        let tomorrow = Utc::now() + chrono::Days::new(1);
        uendorsements.tcb_info.next_update = tomorrow;
        uendorsements.qe_id_info.next_update = tomorrow;
        uendorsements.qe_id_info.tcb_evaluation_data_number = SGX_TCB_EVALUATION_DATA_NUMBER_MIN;
        uendorsements.tcb_info.tcb_evaluation_data_number = SGX_TCB_EVALUATION_DATA_NUMBER_MIN;
        FakeAttestationBuilder {
            signing_info,
            uevidence,
            uendorsements,
        }
    }

    pub fn attest(self) -> Result<Attestation, super::Error> {
        attest_impl(
            self.evidence,
            self.endorsements,
            &self.root_key,
            SystemTime::now(),
        )
    }
}

pub(crate) struct FakeAttestationBuilder {
    pub signing_info: SigningInfo,
    pub uevidence: Evidence<'static>,
    pub uendorsements: SgxEndorsements,
}

impl FakeAttestationBuilder {
    fn sign_data(data: &[u8], key: &SigningKey) -> Signature {
        key.sign(data)
    }

    pub fn sign(mut self) -> FakeAttestation {
        self.uevidence.quote.support.attest_pub_key =
            self.signing_info.serialize_attest_public_key();
        self.uevidence
            .quote
            .support
            .qe_report_body
            .sgx_report_data_bytes = [0; 64];
        let hash = {
            let mut h = sha2::Sha256::new();
            h.update(&self.uevidence.quote.support.attest_pub_key[..]);
            h.update(self.uevidence.quote.support.auth_data);
            h.finalize()
        };
        self.uevidence
            .quote
            .support
            .qe_report_body
            .sgx_report_data_bytes[0..32]
            .copy_from_slice(&hash);

        self.uevidence.quote.support.isv_signature =
            Self::sign_data(self.uevidence.quote.data(), &self.signing_info.attest_key);
        self.uevidence.quote.support.qe_report_signature = Self::sign_data(
            self.uevidence.quote.support.data(),
            &self.signing_info.pck_chain[0].signing_key,
        );

        self.uendorsements.root_crl = self.signing_info.root_crl();
        self.uendorsements.pck_issuer_crl = self.signing_info.pck_crl();
        self.uendorsements.qe_id_issuer_chain = CertChain::from_certs(
            self.signing_info
                .qe_id_issuer_chain
                .into_iter()
                .map(|tc| tc.x509)
                .collect(),
        );
        self.uendorsements.tcb_issuer_chain = CertChain::from_certs(
            self.signing_info
                .tcb_issuer_chain
                .into_iter()
                .map(|tc| tc.x509)
                .collect(),
        );
        self.uendorsements.pck_issuer_crl_chain = CertChain::from_certs(
            self.signing_info
                .pck_issuer_crl_chain
                .into_iter()
                .map(|tc| tc.x509)
                .collect(),
        );
        self.uevidence.quote.support.pck_cert_chain = CertChain::from_certs(
            self.signing_info
                .pck_chain
                .into_iter()
                .map(|tc| tc.x509)
                .collect(),
        );
        FakeAttestation {
            root_key: *self.signing_info.root.signing_key.verifying_key(),
            evidence: self.uevidence,
            endorsements: self.uendorsements,
        }
    }
}
