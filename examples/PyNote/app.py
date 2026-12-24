import json, os, secrets, threading, time, uuid
from pathlib import Path
from flask import Flask, redirect, render_template_string, request

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 64 * 1024
DATA = Path(os.environ.get("APP_DATA", ".")) / "notes.json"
LOCK = threading.Lock()
TOKEN = secrets.token_hex(16)

def load():
    if not DATA.exists():
        return []
    try:
        notes = json.loads(DATA.read_text(encoding="utf-8"))
        # notes saved by the first demo were plain strings
        return [n if isinstance(n, dict) else {"id": f"old{i}", "text": n} for i, n in enumerate(notes)]
    except ValueError:  # keep the damaged file for recovery
        DATA.rename(DATA.with_name(f"notes-bad-{int(time.time())}.json"))
        return []

def save(notes):
    tmp = DATA.with_suffix(".tmp")
    tmp.write_text(json.dumps(notes), encoding="utf-8")
    tmp.replace(DATA)  # atomic: never leaves a half-written file

PAGE = """<!doctype html>
<meta name="viewport" content="width=device-width, initial-scale=1">
<link rel="stylesheet" href="/_dock/dock.css">
<style>.note{white-space:pre-wrap;overflow-wrap:anywhere} summary{padding:8px 0}</style>
<h1>Notes</h1>
<form method="post" action="/add">
  <input type="hidden" name="token" value="{{ token }}">
  <textarea name="text" rows="3" placeholder="Write a note" maxlength="5000" required></textarea>
  <button>Add</button>
</form>
<form method="get" action="/">
  <input name="q" value="{{ q }}" placeholder="Search, then press Enter">
</form>
{% for n in notes %}
<div class="card">
  <div class="note">{{ n.text }}</div>
  <details><summary>Edit</summary>
    <form method="post" action="/edit/{{ n.id }}">
      <input type="hidden" name="token" value="{{ token }}">
      <textarea name="text" rows="4" maxlength="5000" required>
{{ n.text }}</textarea>
      <button>Save</button>
    </form>
  </details>
  <details><summary>Delete</summary>
    <form method="post" action="/delete/{{ n.id }}">
      <input type="hidden" name="token" value="{{ token }}">
      <button class="danger">Yes, delete</button>
    </form>
  </details>
</div>
{% else %}<p>No notes found.</p>{% endfor %}
"""

@app.get("/")
def home():
    q = request.args.get("q", "").strip()
    with LOCK:
        notes = [n for n in load() if q.lower() in n["text"].lower()]
    return render_template_string(PAGE, notes=notes, q=q, token=TOKEN)

@app.post("/add")
@app.post("/<any(edit, delete):action>/<note_id>")
def change(action="add", note_id=None):
    if request.form.get("token") != TOKEN:
        return redirect("/")
    text = request.form.get("text", "").replace("\r\n", "\n").strip()[:5000]
    with LOCK:
        notes = load()
        if action == "delete":
            notes = [n for n in notes if n["id"] != note_id]
        elif text and action == "add":
            notes.insert(0, {"id": uuid.uuid4().hex, "text": text})
        elif text:
            for n in notes:
                if n["id"] == note_id:
                    n["text"] = text
        save(notes)
    return redirect("/")

app.run(host=os.environ.get("HOST", "127.0.0.1"), port=int(os.environ.get("PORT", 5000)))
