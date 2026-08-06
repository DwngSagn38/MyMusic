from flask import Flask, request, send_file, jsonify
import subprocess
import uuid
import os
import threading
import time

app = Flask(__name__)

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DOWNLOAD_DIR = os.path.join(BASE_DIR, "downloads")
COOKIES_FILE = os.path.join(BASE_DIR, "cookies.txt")

os.makedirs(DOWNLOAD_DIR, exist_ok=True)

def cleanup_file(path, delay=120):
    def _clean():
        time.sleep(delay)
        try:
            if os.path.exists(path):
                os.remove(path)
                print(f"[CLEANUP] Removed {path}")
        except Exception as e:
            print("[CLEANUP ERROR]", e)
    threading.Thread(target=_clean, daemon=True).start()


@app.route("/mp3")
def mp3():
    url = request.args.get("url")
    if not url:
        return jsonify({"error": "missing url"}), 400

    uid = str(uuid.uuid4())
    output_template = os.path.join(DOWNLOAD_DIR, f"{uid}.%(ext)s")
    mp3_path = os.path.join(DOWNLOAD_DIR, f"{uid}.mp3")

    cmd = [
        "yt-dlp",
        "--cookies", COOKIES_FILE,
        "--js-runtimes", "node",
        "--user-agent", "com.google.android.youtube/18.11.34 (Linux; U; Android 13)",
        "--add-header", "X-YouTube-Client-Name:3",
        "--add-header", "X-YouTube-Client-Version:18.11.34",
        "-f", "bestaudio",
        "--extract-audio",
        "--audio-format", "mp3",
        "--audio-quality", "0",
        "--no-playlist",
        "-o", output_template,
        url
    ]

    print("\n====== RUN CMD ======")
    print(" ".join(cmd))
    print("=====================\n")

    try:
        process = subprocess.Popen(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True
        )

        stdout, stderr = process.communicate()

        print("\n====== YT-DLP STDOUT ======")
        print(stdout)
        print("====== YT-DLP STDERR ======")
        print(stderr)
        print("===========================\n")

        if process.returncode != 0:
            return jsonify({
                "error": "yt-dlp failed",
                "detail": stderr.strip()
            }), 500

    except Exception as e:
        print("\n====== PYTHON ERROR ======")
        print(str(e))
        print("==========================\n")
        return jsonify({"error": str(e)}), 500

    if not os.path.exists(mp3_path):
        return jsonify({"error": "mp3 not found"}), 500

    cleanup_file(mp3_path)

    return send_file(
        mp3_path,
        mimetype="audio/mpeg",
        as_attachment=True,
        download_name="audio.mp3"
    )


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=8080, threaded=True)