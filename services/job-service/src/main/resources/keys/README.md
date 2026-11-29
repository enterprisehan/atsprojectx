# DEV-ONLY Auth Service public key

`public_key.pem` in this directory is a **development and test fixture only**,
copied from auth-service's dev keypair so a fresh clone of job-service boots
and runs its test suite with zero setup.

job-service never holds a private key — it only ever verifies tokens issued
by auth-service, never issues its own. Any real (staging/production)
deployment **must** set:

- `AUTH_JWT_PUBLIC_KEY`

to the public key of whatever keypair auth-service is actually signing with
in that environment (see `config/JwtConfig.java` for the resolution order:
inline PEM, then a filesystem path, then this bundled dev fallback). The
value must match auth-service's real private key for that environment, or
every token this service receives will fail signature validation.
