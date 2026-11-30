# Chatter relay

Run with `npm start` (or `node server.js`). The relay supports account registration/login, online text messages and media attachments.

## Accounts

- `POST /register` creates a unique username and password account.
- `POST /login` verifies the account and issues a session token.
- Passwords are stored as salted scrypt hashes; the raw password is never written to the account file.
- Account records are stored in `server/users.json` (excluded by `.gitignore`). Back up this file and keep it on persistent server storage.
- All online message, stream, delete, and upload requests require the issued session token.

Usernames are 3–32 characters and may contain letters, numbers, `.`, `_`, and `-`. Passwords must be 8–128 characters.

## Messages and media

- `POST /send` relays a text or Chatter media-reference message.
- `POST /upload` accepts authenticated JSON uploads and returns a public `/uploads/...` URL.
- `GET /uploads/...` serves uploaded attachments to the recipient.
- Attachments are limited to 12 MB by the Android client. The relay stores them under `server/uploads`.

The upload directory and `users.json` must be on persistent storage if files and accounts need to survive a server restart or redeploy. The default Render filesystem may be ephemeral unless a persistent disk is configured. SMS chats remain text-only; attachments and voice messages are available in Online chats.
