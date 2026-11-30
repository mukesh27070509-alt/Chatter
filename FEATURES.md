# Chatter feature update

This update extends the existing Android Compose app and relay server.

## Conversation list
- Search across conversation names/usernames and message text.
- Pinned conversations stay above other conversations.
- Archived conversations are removed from the main list and shown in Archived.
- Create chat folders and move conversations between folders.
- Unread and muted indicators; long-press a chat for actions.

## Conversation controls
- Per-chat wallpaper presets and app-wide Light, Dark, and System appearance modes.
- Per-chat notification sound selection (default, chime, bell, silent) and mute.
- Mark a conversation unread.
- Disappearing message retention: off, 24 hours, 7 days, or 90 days. Expired messages are removed from the local message store when it is read.
- Drafts are saved locally as the user types.
- Block/unblock locally hides the blocked conversation's messages and suppresses its notifications; it does not block the account on other devices.
- Report account posts a report to the relay server's `reports.json` file.

## Message tools
- Long-press a message and choose Select message, then select more messages by tapping them.
- Copy or delete selected messages.
- Search within the open conversation.

## Profile
- Settings displays a QR code for `chatter://profile/@username` and offers profile-link sharing.

## Deployment
- Deploy the updated `server/server.js` for report submission support.
- The relay server writes account data, uploads, and reports to local files. Configure persistent disk/storage on the hosting provider to retain them across redeployments.
- Per-chat controls, drafts, folders, wallpapers, and message expiry are stored locally on each device.
