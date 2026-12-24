# PocketDock
An Android launcher for your own mini apps (arm64, Android 10+).

## Build
Push to GitHub, run **Actions > Build APK**, download `PocketDock-apk`.

## App zip structure
`app.json` must be at the **root** of the zip. Zip the files, not their folder.

    notes.zip
    ├── app.json
    ├── icon.png            optional, square
    ├── app.py              server or CLI code
    ├── requirements.txt    optional
    └── static/ ...         your other files

### app.json
| Field | Needed for | Meaning |
|---|---|---|
| `id` | all | Unique; up to 50 chars: `a-z`, `0-9`, single `.` or `-` between them |
| `title` | all | Name in the drawer |
| `type` | all | `static`, `server` or `cli` |
| `entry` | static | HTML file to open |
| `start` | server, cli | Command run from the app folder |
| `runtime` | server, cli | `python`, `node` or `shell` |
| `install` | optional | Runs before first start after each import |
| `icon` | optional | Image file |
| `permissions` | optional | `location`, `camera`, `microphone`, `internet`, each with a reason |

**HTML app**

    {"id":"demo.web","title":"Web","type":"static","entry":"index.html"}

Apps are offline unless `internet` is allowed. Use relative paths.

**Python server**

    {"id":"demo.flask","title":"Flask","type":"server","runtime":"python",
     "install":"pip install -r requirements.txt","start":"python app.py"}

    # app.py
    import os
    from flask import Flask
    app = Flask(__name__)
    @app.get("/")
    def home(): return "Hello"
    app.run(host=os.environ["HOST"], port=int(os.environ["PORT"]))

**Node server**: `"runtime":"node","install":"npm install","start":"node server.js"`,
listening on `process.env.PORT` and `process.env.HOST`.

**CLI**: `{"id":"demo.cli","title":"Tool","type":"cli","runtime":"python","start":"python main.py"}`

Environment: `PORT`, `HOST`, `APP_DATA` (kept on updates), `APP_TOKEN`.
Importing the same `id` updates the app. Zips are limited to 100 MB unpacked.

Permissions limit web pages only, not Python, Node or CLI code.

## Adding apps
**Add** opens a window with three choices:

- **Zip file**, as described above.
- **Folder**: a folder that is one app, or holds many (up to two levels deep). Edits are copied when an app is
  opened; **Rescan folders** finds new apps. Changing `app.json`, `requirements.txt` or `package.json` runs
  `install` again. PocketDock only reads the folder, and skips `.git`, `__pycache__` and, for server and CLI
  apps, `node_modules`. Android does not allow picking the storage root or Download itself, so use a subfolder.
- **GitHub**: `owner/repo` or `https://github.com/owner/repo/tree/<branch>/<folder>`. Every app found is added.
  Public repositories only; branch names containing `/` are not supported.

Long press an app to **Update** it from GitHub. Zip apps get the button too if `app.json` has
`"github": "owner/repo"`. An update replaces the app's code; `APP_DATA` is kept.

## Theme and UI kit
Optional for static and server apps:

    <link rel="stylesheet" href="/_dock/dock.css">

It styles buttons, forms, inputs and tables to match PocketDock, and follows theme changes.
Classes: `.card`, `.row`, `.table` (scrolls wide tables), `.muted`, `button.secondary`, `button.danger`.
Variables: `--dock-bg`, `--dock-surface`, `--dock-text`, `--dock-muted`, `--dock-border`, `--dock-primary`,
`--dock-on-primary`, `--dock-tint`, `--dock-danger`, `--dock-radius`.

For scripts, `GET /_dock/theme.json` returns `{dark, accent, mode, colors}`. After load, the same object is in
`window.dockTheme`, and a `dockthemechange` event fires on load and on every change.

For desktop development, copy `app/src/main/assets/dock/dock.css` into your app.

## Shell
- **Select** shows the output as selectable text; long press to copy, or use **Copy all**.
- **Paste** inserts the clipboard (multi-line text may run at once).
- **Keys** shows or hides the key bar. Colors and font size are in Settings (home screen cog).
- **Env** backs up, restores or resets Alpine. Logs are in `/apps/<id>/logs`.

## Updating and releases
To install updates over old builds, save a fixed key as the secret `DEBUG_KEYSTORE_BASE64`:

    keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 10000
    base64 -w0 debug.keystore

Push a tag such as `v0.3.0` to publish a release.

## Signed release build
Create a key once, and back it up together with its password:

    keytool -genkeypair -keystore release.keystore -alias pocketdock -keyalg RSA -keysize 4096 -validity 10000
    base64 -w0 release.keystore

Add the secrets `RELEASE_KEYSTORE_BASE64` and `RELEASE_PASSWORD`, then run **Actions > Release APK**.
