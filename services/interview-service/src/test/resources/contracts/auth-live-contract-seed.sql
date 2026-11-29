-- Seed for AuthServiceLiveContractTest. Run ONLY against a throwaway database
-- behind a throwaway auth-service; see that test's comment for the steps.
INSERT INTO users (id, tenant_id, username, password, name, email, user_type, is_active, is_verified,
                   otp_attempts, image_deleted)
VALUES
    (9001, 'live-tenant-a', 'live.caller.a', 'not-a-login', 'Caller A', 'caller.a@live.test', 'RECRUITER', TRUE, TRUE, 0, FALSE),
    (9002, 'live-tenant-a', 'live.alice', 'not-a-login', 'Alice', 'Alice@Live.Test', 'INTERVIEW_PANELIST', TRUE, TRUE, 0, FALSE),
    (9003, 'live-tenant-a', 'live.shared.a', 'not-a-login', 'Shared A', 'shared@live.test', 'INTERVIEW_PANELIST', TRUE, TRUE, 0, FALSE),
    (9004, 'live-tenant-a', 'live.twin.one', 'not-a-login', 'Twin One', 'twin@live.test', 'INTERVIEW_PANELIST', TRUE, TRUE, 0, FALSE),
    (9005, 'live-tenant-a', 'live.twin.two', 'not-a-login', 'Twin Two', 'TWIN@live.test', 'RECRUITER', TRUE, TRUE, 0, FALSE),
    (9006, 'live-tenant-a', 'live.gone', 'not-a-login', 'Gone', 'gone@live.test', 'INTERVIEW_PANELIST', FALSE, TRUE, 0, FALSE),
    (9007, 'live-tenant-a', 'live.candidate', 'not-a-login', 'Candidate', 'candidate@live.test', 'CANDIDATE', TRUE, TRUE, 0, FALSE),
    (9101, 'live-tenant-b', 'live.caller.b', 'not-a-login', 'Caller B', 'caller.b@live.test', 'RECRUITER', TRUE, TRUE, 0, FALSE),
    (9102, 'live-tenant-b', 'live.shared.b', 'not-a-login', 'Shared B', 'shared@live.test', 'INTERVIEW_PANELIST', TRUE, TRUE, 0, FALSE);
