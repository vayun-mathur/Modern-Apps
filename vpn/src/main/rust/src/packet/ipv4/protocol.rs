// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.
//
// This file incorporates work covered by the following copyright and
// permission notice:
//
//   Copyright (c) Mullvad VPN AB. All rights reserved.
//
// SPDX-License-Identifier: MPL-2.0
#![allow(clippy::doc_markdown)]

use std::fmt::Debug;

use crate::packet::DecodeError;

/// Type of the `protocol`/`next_header` fields of IPv4 and IPv6.
///
/// The value indicates what is stored in the IP packet.
#[repr(transparent)]
#[derive(Clone, Copy, PartialEq, Eq)]
pub struct IpNextProtocol(u8);

impl IpNextProtocol {
    /// Construct from a raw protocol number byte.
    pub const fn from_u8(v: u8) -> Self {
        Self(v)
    }

    /// Return the raw protocol number byte.
    pub const fn as_u8(self) -> u8 {
        self.0
    }

    /// View this protocol number as a 1-byte slice.
    pub fn as_bytes(&self) -> &[u8] {
        std::slice::from_ref(&self.0)
    }

    /// Parse a single-byte slice into an [`IpNextProtocol`].
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        match bytes {
            [b] => Ok(Self(*b)),
            _ => Err(DecodeError::InvalidSourceSize),
        }
    }
}

include!("protocol_part1.rs");
include!("protocol_part2.rs");
