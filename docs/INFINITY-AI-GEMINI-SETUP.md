# INFINITY AI — Gemini setup

INFINITY AI uses the Gemini Developer API through the Windows Companion. Android never receives the provider API key and never calls Google directly.

## Security boundary

- The Android client first validates the Windows Companion TLS 1.3 certificate pin and presents its enrolled client certificate (mTLS).
- Chat requires a separate CONNECT session containing both `identity.read` and `ai.chat`.
- Windows issues `ai.chat` only when `INFINITY_ENABLE_AI_CHAT=true` is set by the administrator.
- Each chat request is bound to the certificate fingerprint, session bearer token, session ID, and revocable operation lease.
- Revoking the device or CONNECT session cancels admitted AI work.
- Prompts are limited to 8,000 characters; upstream calls have a 45-second timeout and output is bounded.
- The Gemini key is read only from the Windows Companion process environment. It must never be placed in Android resources, profiles, source control, logs, or chat messages.

## Windows configuration

1. Create a Gemini API key in Google AI Studio.
2. On the Windows PC, open **System Properties → Advanced → Environment Variables** as an administrator.
3. Under **System variables**, create `GEMINI_API_KEY` with the API key value.
4. Create `INFINITY_ENABLE_AI_CHAT` with value `true` only when the owner intends to allow AI chat.
5. Optionally set `INFINITY_GEMINI_MODEL`; the default is `gemini-2.5-flash`.
6. Restart the INFINITY Windows Companion service so it receives the new machine environment.

To disable the feature, set `INFINITY_ENABLE_AI_CHAT` to `false` (or remove it) and restart the service. Existing AI sessions are still subject to the normal CONNECT session expiry and revocation checks.

## Free-tier limitations and privacy

The Gemini Developer API free tier has model availability and request/token quotas that can change. When a quota is exhausted, INFINITY AI reports provider unavailability; it does not silently switch to a paid tier. The free tier terms state that submitted content may be used to improve Google's products. Do not send passwords, private keys, financial records, or other sensitive information through the free-tier service. Review Google's current pricing, quotas, and data-use terms before enabling it:

- https://ai.google.dev/gemini-api/docs/pricing
- https://ai.google.dev/gemini-api/docs/api-key

## Validation status

Code integration is not equivalent to a live provider test. A valid Gemini key, the administrator switch, a Windows service restart, successful CI, and a real Android-to-Windows CONNECT session are required before calling the feature operational. No public RDP listener or file-transfer capability is enabled by this feature.
