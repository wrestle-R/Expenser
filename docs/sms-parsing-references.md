# SMS import

Kotlin captures candidates after sign-in and permission. WorkManager sends queued messages over HTTPS to the authenticated Expenser parser. The server applies deterministic rules. Completed INR transactions are saved automatically, excluded messages are ignored, and unresolved alerts go to review. The parser sends no SMS to an external model.

Tests cover debit and credit, Indian currency grouping, dates in IST, sender formats, refunds, negations, payment requests and conflicting movements. Anonymized fixtures are in `next/lib/fixtures/bank-sms.json`.

The app encrypts local record and pending edit payloads with Android Keystore AES-GCM. Server financial-field encryption uses AES-256-GCM with a server-held key. Authentication and ownership metadata support sign-in and access control. The server can process decrypted records and receives SMS text during parsing.
