# PocketDock
Push to GitHub, run **Actions > Build APK**, download `PocketDock-apk`. arm64 phones only.

## App format
A zip with `app.json` at its root.

    {"id":"demo.flask","title":"Demo","version":"1","type":"server","runtime":"python",
     "install":"pip install -r requirements.txt","start":"python app.py",
     "permissions":{"location":"why","camera":"why","microphone":"why","internet":"why"}}

- `type`: `static` (needs `entry`), `server` or `cli` (need `start`)
- `runtime`: `python`, `node` or `shell`; optional `icon`, `install`
- Servers must listen on `127.0.0.1` and the `PORT` variable. `APP_DATA` is a folder kept on updates.
- Permissions limit web pages only, not Python/Node/CLI code.

## Linux environment
The shell and app runtimes use [PDN](https://github.com/EMERLADD/proot-distro-nolib) (PRoot-based Linux on Android). The default distro is Alpine; you can pick Ubuntu/Debian/Arch in Settings (applies on reset/reinstall).

## Updating without uninstalling
Create a key once, then save its base64 text as the repo secret `DEBUG_KEYSTORE_BASE64`:

    keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 10000
    base64 -w0 debug.keystore

## Releases and logs
Push a tag such as `v0.3.0` to publish a release. Set the signing secret first.
Logs of the last 5 runs are in `/apps/<id>/logs` (open Shell).
