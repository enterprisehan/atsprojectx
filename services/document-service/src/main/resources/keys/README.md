# DEV-ONLY Auth Service public key

`public_key.pem` here is a development/test fixture only, copied from
auth-service's dev keypair. document-service never holds a private key — it
only verifies tokens issued by auth-service. Production must set
`AUTH_JWT_PUBLIC_KEY` to the real public key for that environment (see
`config/JwtConfig.java`).
