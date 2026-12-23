# Privacy

Codeclyra works on your phone. Your videos, music and photos are never sent anywhere.

- No ads, analytics, crash reports, tracking or account. There is no Codeclyra server.
- Settings, the list of finished jobs and unfinished work stay in the app's private storage. Uninstalling deletes them.
  Files you converted stay where you saved them.
- The FFmpeg inside the app is built without any network support.

## Internet

| When | To | Why |
|---|---|---|
| When you open the app, at most once a day. Off: *About › Check automatically* | `github.com`, the small file `update.json` of this project's newest release | Is there a new version? |
| Only when you tap *Update* | `github.com` and GitHub's download servers | Download it |

GitHub sees your IP address and the time, like any website you visit. Nothing about you, your phone or your files is sent.

## Permissions

| Permission | Why |
|---|---|
| Videos, music (storage on older phones) | Show and read the files you choose |
| Position in photos and videos | Keep the GPS position of a video in its converted copy |
| Notifications, foreground service, keep awake | Go on converting in the background and show the progress |
| Internet | Look for new versions, as described above |
| Install apps | Install a new version of Codeclyra that you asked for |
