# DEV/TEST-ONLY RSA keypairs (publicly known)

Every `.pem` in this directory is in the Git history, so these keys are **publicly
known**. They exist only so the test suite and native local runs work without setup.
They must never sign or verify a token in any shared, staging or production
environment.

## How they are kept out of real deployments (Stage A1)

- **Not packaged.** `pom.xml` excludes `keys/**` from the jar and puts these files on
  the *test* classpath only. The Dockerfile and `.dockerignore` keep them out of the
  image too, and `PackagedKeyExclusionTest` fails the build if key material reaches
  `target/classes`.
- **Fail closed.** With no key configured, auth-service does not start, whatever its
  Spring profiles are called. The bundled fallback is used only when
  `AUTH_INSECURE_DEVELOPMENT_MODE=true`. That setting cannot be combined with a
  `prod`/`production` profile.
- **Denylisted.** These keys' fingerprints are listed in `KeyMaterial.EXPOSED_KEYS`. Even if
  one is configured explicitly (copied to a file or pasted inline), startup fails unless
  development mode is on.

## Files

| File | Purpose | Real environments set |
|---|---|---|
| `private_key.pem` / `public_key.pem` | user access/refresh JWT (RSA 4096) | `AUTH_JWT_PRIVATE_KEY` (+ optional `AUTH_JWT_PUBLIC_KEY`, derived when omitted) |
| `auth_service_token_private_key.pem` / `auth_service_token_public_key.pem` | Auth to Notification service tokens | `AUTH_SERVICE_TOKEN_PRIVATE_KEY`; Notification gets the public half as `AUTH_SERVICE_TOKEN_PUBLIC_KEY` |

Each value is inline PEM or a path to a PEM file readable by the process: unencrypted PKCS#8
(`BEGIN PRIVATE KEY`) or X.509 (`BEGIN PUBLIC KEY`), RSA, at least 2048 bits.

## Local use

- **Tests:** `application-test.yaml` sets `auth.insecure-development-mode: true`. Tests that
  check production behaviour generate their own keys.
- **Native run:** `local-dev/scripts/run-auth-service.ps1` sets
  `AUTH_INSECURE_DEVELOPMENT_MODE=true` and points the three key settings at these files.
- **Docker / k8s local stacks:** they generate their own keys per machine and need neither
  these files nor development mode.

Downstream services (job, candidate, application, document, interview, offer) only ever
need the public key; none of them may be given a private key.

Seeing these keys flagged by a secret scanner is expected; they are listed in
`.gitleaksignore`. The only real fix is to rotate every environment away from them. See
`AUTH_SERVICE_STAGE_A1_SIGNING_KEY_REMEDIATION.md` at the repository root.
