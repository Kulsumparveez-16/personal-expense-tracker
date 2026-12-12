# Local account and password recovery update
- Open the app on localhost. Register a unique local username (3–24 letters, numbers or underscores) and a password of at least 12 characters.
- Save the randomly generated recovery code privately; the app displays it only once. Then log in.
- Forgot password? Enter your username, saved recovery code, and a new password. Save the replacement code. The old code and old sessions are invalidated.
- Passwords are salted and hashed using PBKDF2-HMAC-SHA256. Recovery codes are random and stored as hashes, not plaintext. Login sessions expire after eight hours or when the app restarts.
- Every account has its own expense file under the existing data directory. The old anonymous expense file is retained but not imported automatically or made visible to new users.
- Local Eclipse data and Docker deployment data are separate. Docker's existing named volume expense-data preserves accounts and expenses across redeployments; other laptops running the image start with their own data. Never commit data/ or real credentials to GitHub.
- This is an HTTP localhost classroom demonstration, not a public production authentication system. Use fake demo information. No email server or shared cloud database. If both password and recovery code are lost, there is no built-in recovery.
- Jenkinsfile, Dockerfile and Maven settings are unchanged. /health remains public locally for the existing automated smoke and monitoring checks.
