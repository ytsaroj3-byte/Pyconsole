# PY ZIP CONSOLE

Termux-style Python runner for Android. Upload a .zip, pick main.py, press START.
Python 3.11 is embedded (Chaquopy) - no server needed.

## Build the APK with GitHub Actions
1. Put ALL files of this folder in a GitHub repo (the hidden folder `.github/workflows/build.yml` must be included;
   if it is missing, create that path by hand and paste the content of `build-workflow.yml`).
2. Open the repo -> Actions -> "Build APK" -> (Run workflow). Wait ~5-10 min.
3. Open the finished run -> Artifacts -> app-debug -> unzip -> app-debug.apk -> install.

## Using the app
- UPLOAD ZIP: pick your project zip. PROJECT: switch projects. Entry dropdown: choose the file to run.
- START / STOP / EXIT, input bar sends text to input(). CMD 1-3: tap to send, long-press to edit.
- INSTALL REQ: reads requirements.txt and downloads PURE-PYTHON packages from PyPI into the project.
  Packages with native code (e.g. aiohttp, pycryptodome, numpy) cannot be installed at runtime;
  add them in app/build.gradle.kts inside `pip { install("name") }` if Chaquopy supports them, then rebuild.
- Scripts keep running with the screen off (foreground service). Allow notifications + battery exemption.
- Logs: SAVE LOG writes a .txt to the app's external files folder.
