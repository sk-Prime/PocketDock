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
