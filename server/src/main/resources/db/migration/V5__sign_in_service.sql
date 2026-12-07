-- Sign-in moves to the sign-in service (Keycloak): it keeps the passwords, the server keeps none.
-- Each account is linked to its sign-in service user by "subject" (the user's id there).
-- Older accounts get linked on their first sign-in through the service, by their confirmed email.
ALTER TABLE accounts ADD COLUMN subject TEXT UNIQUE;
ALTER TABLE accounts DROP COLUMN password_hash;
ALTER TABLE accounts DROP COLUMN salt;
