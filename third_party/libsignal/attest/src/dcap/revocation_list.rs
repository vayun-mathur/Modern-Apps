//
// Copyright 2022 Signal Messenger, LLC.
// SPDX-License-Identifier: AGPL-3.0-only
//

use std::time::SystemTime;

use der::Decode;
use der::oid::ObjectIdentifier;
use x509_cert::crl::CertificateList;

use crate::dcap::{Error, Expireable, Result};
use crate::util;

const OID_AUTHORITY_KEY_IDENTIFIER: ObjectIdentifier = ObjectIdentifier::new_unwrap("2.5.29.35");
const OID_CRL_NUMBER: ObjectIdentifier = ObjectIdentifier::new_unwrap("2.5.29.20");

#[derive(Debug)]
pub(crate) struct RevocationList {
    crl: CertificateList,
}

impl Expireable for RevocationList {
    fn valid_at(&self, timestamp: SystemTime) -> bool {
        self.crl
            .tbs_cert_list
            .next_update
            .map(|next_update| timestamp < next_update.to_system_time())
            .unwrap_or(false)
    }
}

impl RevocationList {
    pub fn from_der_data(mut data: &[u8]) -> Result<RevocationList> {
        // Open Enclave endorsement fields are null-terminated; OpenSSL's d2i_X509_CRL
        // silently stopped at the end of the DER TLV while `der` requires exact length.
        util::strip_trailing_null_byte(&mut data);
        let crl = CertificateList::from_der(data)
            .map_err(|e| Error::new(format!("invalid DER CRL: {e}")))?;

        // All RFC 5280 CRLs should have authority key identifiers and a CRL number.
        let extensions = crl
            .tbs_cert_list
            .crl_extensions
            .as_deref()
            .unwrap_or(&[]);
        let has_akid = extensions
            .iter()
            .any(|ext| ext.extn_id == OID_AUTHORITY_KEY_IDENTIFIER);
        let has_crl_num = extensions.iter().any(|ext| ext.extn_id == OID_CRL_NUMBER);

        if !has_akid || !has_crl_num {
            return Err(Error::new("CRL missing required extension"));
        }

        Ok(RevocationList { crl })
    }

    #[cfg(test)]
    pub fn from_crl(crl: CertificateList) -> RevocationList {
        RevocationList { crl }
    }

    pub fn crl(&self) -> &CertificateList {
        &self.crl
    }
}
