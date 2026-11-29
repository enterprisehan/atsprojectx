# Keys in this directory

`public_key.pem` — auth-service's DEV access-token public key (verifies staff/candidate JWTs).

`application_service_token_private_key.pem` / `application_service_token_public_key.pem` —
a DEV/TEST-ONLY RS256 key pair (Candidate Lifecycle Step 4). Application Service signs
the short-lived service tokens it presents to auth-service
(`POST /internal/v1/candidate-accounts/provision`), candidate-service
(`GET /internal/v1/candidates/{id}/account-contact`) and job-service
(`GET /internal/v1/jobs/{id}/candidate-view`) with the private half.
`ServiceTokenKeyConfig` falls back to it only when `APPLICATION_SERVICE_TOKEN_PRIVATE_KEY`
is unset, with a startup warning. Real environments must set that variable and give
auth-service, candidate-service and job-service the public half as `APPLICATION_SERVICE_TOKEN_PUBLIC_KEY`.
A secret scanner flagging this committed dev key is expected.

`offer_service_public_key.pem` — the public half of Offer Service's DEV/TEST-ONLY service-token
key (`offer-service/src/main/resources/keys/offer_service_private_key.pem`). `OfferServiceKeyConfig`
uses it to verify Offer Service's tokens on `/internal/**` only when `OFFER_SERVICE_JWT_PUBLIC_KEY`
is unset. Without it the internal boundary rejects every call (HTTP 401).

There is deliberately no Interview Service key here. `InterviewServiceKeyConfig` reads
`INTERVIEW_SERVICE_JWT_PUBLIC_KEY` only; unset, every Interview Service token is rejected
(HTTP 401) and Offer Service's tokens are unaffected. Local key pairs come from
`local-dev/docker/dev-secrets/generate.sh`.
