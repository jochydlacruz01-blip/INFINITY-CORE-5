# INFINITY CONNECT Pairing Challenge V1

This document defines the signed pairing-challenge byte contract. It is separate from the later network enrollment-request protocol.

## Cryptographic profile

- CA key: ECDSA P-256.
- Signature: ECDSA with SHA-256 (SHA256withECDSA).
- CA certificate: X.509 CA root, valid at verification time, with explicit keyCertSign usage.
- Pin: uppercase hexadecimal SHA-256 of the exact DER-encoded CA certificate.
- Signature encoding: ASN.1 DER ECDSA signature, transported as unpadded base64url.
- Nonce: exactly 32 random bytes, transported as unpadded base64url.
- Maximum challenge lifetime: 300,000 ms.

The profile matches the Windows Companion local CA generator and CSR issuance profile. P-384/SHA-384 is not accepted.

## JSON fields

The payload is a flat JSON object containing exactly these fields; duplicate, missing, or unknown fields are invalid:

- protocolVersion: integer, exactly 1.
- requestId: canonical lowercase UUID.
- companionDeviceId: canonical lowercase UUID.
- issuedAtUnixMs and expiresAtUnixMs: non-negative Unix milliseconds.
- nonce: 32-byte unpadded base64url.
- caSha256: 64-character uppercase hexadecimal certificate pin.
- signature: unpadded base64url DER ECDSA signature.

## Signed bytes

The verifier signs/verifies this exact concatenation, with all integers in network byte order (big-endian):

1. ASCII bytes of INFINITY-CONNECT-PAIRING-CHALLENGE-V1, followed by one NUL byte.
2. protocolVersion as unsigned 16-bit integer.
3. requestId as the 16 UUID bytes in RFC 4122/network order.
4. companionDeviceId as the 16 UUID bytes in RFC 4122/network order.
5. issuedAtUnixMs as unsigned 64-bit integer.
6. expiresAtUnixMs as unsigned 64-bit integer.
7. The 32 nonce bytes.
8. The 32 CA fingerprint bytes decoded from caSha256.

No JSON serialization bytes are signed. JSON whitespace and property ordering do not affect the signature.

## Validation status

Android has a deterministic P-256/SHA-256 verification vector covering the byte contract, tampering, identity binding, and strict field parsing. Windows challenge generation and the isolated enrollment listener remain separate implementation work; this document does not claim end-to-end enrollment is available.
