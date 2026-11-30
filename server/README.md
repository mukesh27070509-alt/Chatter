# Chatter relay

Run with `npm start` (or `node server.js`). The relay supports online text messages and media attachments.

- `POST /send` relays a text or Chatter media-reference message.
- `POST /upload` accepts authenticated JSON uploads and returns a public `/uploads/...` URL.
- `GET /uploads/...` serves uploaded attachments to the recipient.
- Attachments are limited to 12 MB by the Android client. The relay stores them under `server/uploads`.

The upload directory must be on persistent storage if attachments need to survive a server restart or redeploy. The default Render filesystem may be ephemeral unless a persistent disk is configured. SMS chats remain text-only; attachments and voice messages are available in Online chats.
