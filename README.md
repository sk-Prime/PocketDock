# PocketDock

PocketDock is an Android app that runs local mini-apps packaged as zip files.

Push to GitHub, run **Actions > Build APK**, then download the `PocketDock-apk` artifact. arm64 phones only.

## PocketDock app structure

An app is a `.zip` file with `app.json` at its **root** (not inside a folder).

```
myapp.zip
├── app.json
├── index.html
├── icon.png      (optional)
└── style.css, script.js, ...
```

### app.json

```json
{
  "manifestVersion": 1,
  "id": "com.example.myapp",
  "title": "My App",
  "version": "1.0.0",
  "type": "static",
  "entry": "index.html",
  "icon": "icon.png"
}
```

| Field | Required | Rule |
| --- | --- | --- |
| `id` | Yes | Up to 50 characters: lowercase letters and digits, separated by single dots or hyphens |
| `title` | Yes | Name shown in the drawer |
| `type` | Yes | Only `static` for now |
| `entry` | Yes | HTML file to open |
| `icon` | No | Square PNG |

`manifestVersion` and `version` are recommended but not checked yet.

### Rules

- Bundle every file in the zip. Apps have no internet access, so CDN links will not load.
- Use relative paths, such as `./script.js`.
- Camera, microphone and location are blocked.
- `localStorage` works.
- Unzipped size limit is 100 MB.
- Importing a zip with the same `id` replaces the app.

Python, Node.js and CLI apps are planned but not supported yet.

## Linux environment

The shell and app runtimes use [PDN](https://github.com/EMERLADD/proot-distro-nolib) (PRoot-based Linux on Android). The default distro is Alpine; you can pick Ubuntu/Debian/Arch in Settings (applies on reset/reinstall).

## Updating without uninstalling

Create a signing key once, then save its base64 text as the repo secret `DEBUG_KEYSTORE_BASE64`:

```sh
keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 10000
base64 -w0 debug.keystore
```

## Releases and logs

- Push a tag such as `v0.3.0` to publish a release (set the signing secret first).
- Logs of the last 5 runs are stored in `/apps/<id>/logs` (open Shell).
