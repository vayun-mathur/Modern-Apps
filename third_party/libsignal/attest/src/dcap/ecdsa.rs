//
// Copyright 2022 Signal Messenger, LLC.
// SPDX-License-Identifier: AGPL-3.0-only
//

use p256::ecdsa::signature::Verifier;
use p256::ecdsa::{DerSignature, Signature, VerifyingKey};

/// Deserialize a 64 byte raw (r || s) P-256 ECDSA Signature.
pub(crate) fn ecdsa_signature_from_bytes(bytes: &[u8; 64]) -> crate::dcap::Result<Signature> {
    Signature::from_slice(bytes)
        .map_err(|e| crate::dcap::Error::new(format!("invalid ECDSA signature: {e}")))
}

pub(crate) fn deserialize_ecdsa_signature<'de, D>(de: D) -> std::result::Result<Signature, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let array: [u8; 64] = hex::deserialize(de)?;
    ecdsa_signature_from_bytes(&array).map_err(|_| {
        serde::de::Error::invalid_value(
            serde::de::Unexpected::Bytes(&array),
            &"a valid raw ECDSA signature",
        )
    })
}

/// Verify a DER-encoded P-256 ECDSA-SHA256 signature (used for X.509 certificates and CRLs).
pub(crate) fn verify_der_ecdsa_sha256(
    public_key: &VerifyingKey,
    tbs_der: &[u8],
    sig_der: &[u8],
) -> bool {
    let Ok(sig) = DerSignature::try_from(sig_der) else {
        return false;
    };
    public_key.verify(tbs_der, &sig).is_ok()
}

pub(crate) trait EcdsaSigned {
    fn data(&self) -> &[u8];
    fn signature(&self) -> &Signature;

    fn verify_signature(&self, public_key: &VerifyingKey) -> crate::dcap::Result<()> {
        let result = public_key.verify(self.data(), self.signature()).is_ok();

        if !result {
            #[cfg(not(fuzzing))]
            return Err(crate::dcap::Error::new("data did not match signature"));
        }

        Ok(())
    }
}
