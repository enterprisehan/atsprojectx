# DEV/TEST-ONLY keys

Every file in this directory is a **development and test fixture only**, so a
fresh clone of offer-service boots and runs its test suite with zero setup.
None of them may be used in any real (staging/production) environment.

| File | What it is | Real environments must set |
|---|---|---|
| `public_key.pem` | auth-service's dev public key; verifies staff access JWTs | `AUTH_JWT_PUBLIC_KEY` |
| `offer_service_private_key.pem` | Offer Service's own dev **private** key; signs the short-lived RS256 service tokens Offer Service sends to Application Service's `/internal/**` boundary | `OFFER_SERVICE_JWT_PRIVATE_KEY` (inline PEM or file path, from a secret manager) |
| `offer_service_public_key.pem` | the matching dev public key, kept here only as a reference | Application Service's `OFFER_SERVICE_JWT_PUBLIC_KEY` must hold the public half of whatever private key Offer Service really uses |

The private key belongs to Offer Service alone: never copy it into Application
Service, the frontend or any other service. When the bundled dev private key is
in use, Offer Service logs a warning at startup.

For local end-to-end runs, start Application Service with
`OFFER_SERVICE_JWT_PUBLIC_KEY` pointing at `offer_service_public_key.pem`
(Application Service ships no Offer Service key, so its internal boundary is
closed until one is configured).
