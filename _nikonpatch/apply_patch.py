# -*- coding: utf-8 -*-
import os, sys, shutil, glob, re

ROOT = sys.argv[1] if len(sys.argv) > 1 else r"C:\dev\speklabcam-revamp"
PKG = os.path.join(ROOT, "app", "src", "main", "java", "com", "spektralab", "android")
SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "files")

def copy_tree():
    dst = os.path.join(PKG, "data", "tether")
    os.makedirs(dst, exist_ok=True)
    for f in glob.glob(os.path.join(SRC, "tether", "*.kt")):
        shutil.copy2(f, os.path.join(dst, os.path.basename(f)))
    nikon = os.path.join(SRC, "tether", "nikon")
    os.makedirs(os.path.join(dst, "nikon"), exist_ok=True)
    for f in glob.glob(os.path.join(nikon, "*.kt")):
        shutil.copy2(f, os.path.join(dst, "nikon", os.path.basename(f)))
    dst2 = os.path.join(PKG, "feature", "cameralink")
    os.makedirs(dst2, exist_ok=True)
    for f in glob.glob(os.path.join(SRC, "feature", "cameralink", "*.kt")):
        shutil.copy2(f, os.path.join(dst2, os.path.basename(f)))

def patch(path, pairs, required=True):
    p = os.path.join(ROOT, path)
    if not os.path.exists(p):
        print("MISS", path); return
    s = open(p, encoding="utf-8").read()
    for old, new in pairs:
        if new.strip() and new in s and old not in s:
            print("SKIP(already)", path, old[:30].replace("\n", " ")); continue
        if old not in s:
            print("ANCHOR-MISS", path, "|", old[:60].replace("\n", " ")); continue
        s = s.replace(old, new, 1)
    open(p, "w", encoding="utf-8").write(s)
    print("PATCHED", path)

copy_tree()

patch("app/src/main/res/xml/share_paths.xml", [
    ("</paths>", '    <files-path name="camera_import" path="camera-import/" />\n</paths>')
])

patch("app/src/main/AndroidManifest.xml", [
    ('    <uses-permission android:name="android.permission.ACCESS_MEDIA_LOCATION" />',
     '''    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
    <uses-feature android:name="android.hardware.usb.host" android:required="false" />
    <uses-permission android:name="android.permission.ACCESS_MEDIA_LOCATION" />''')
])

patch("app/src/main/java/com/spektralab/android/SavedNavigationState.kt", [
    ("internal enum class AppRoute { Home, Editor, FilmStocks, About, ViewingStand, SavedPhotos, ExportTasks, Settings }",
     "internal enum class AppRoute { Home, Editor, FilmStocks, About, ViewingStand, SavedPhotos, ExportTasks, Settings, CameraLink }")
])

patch("app/src/main/java/com/spektralab/android/app/TheiaRoot.kt", [
    ("            AppRoute.ExportTasks, AppRoute.Settings -> AppRoute.Home",
     "            AppRoute.ExportTasks, AppRoute.Settings, AppRoute.CameraLink -> AppRoute.Home"),
    ("            AppRoute.ExportTasks -> ExportTasksScreen",
     '''            AppRoute.CameraLink -> com.spektralab.android.feature.cameralink.CameraLinkScreen(
                vm = vm,
                onBack = { route = AppRoute.Home },
                onOpenEditor = { route = AppRoute.Editor },
            )
            AppRoute.ExportTasks -> ExportTasksScreen'''),
    ("""                onOpenCamera = { requestSystemCamera() },
                onOpenEditor = { route = AppRoute.Editor },""",
     """                onOpenCamera = { requestSystemCamera() },
                onOpenCameraLink = { route = AppRoute.CameraLink },
                onOpenEditor = { route = AppRoute.Editor },""")
])

patch("app/src/main/java/com/spektralab/android/feature/home/HomeShell.kt", [
    ("    onOpenCamera: () -> Unit,", "    onOpenCamera: () -> Unit,\n    onOpenCameraLink: () -> Unit,"),
    ("            onOpenCamera = onOpenCamera,", "            onOpenCamera = onOpenCamera,\n            onOpenCameraLink = onOpenCameraLink,")
])

patch("app/src/main/java/com/spektralab/android/feature/home/HomeScreen.kt", [
    ("""    onOpenCamera: () -> Unit,
    onOpenEditor: () -> Unit,""",
     """    onOpenCamera: () -> Unit,
    onOpenCameraLink: () -> Unit,
    onOpenEditor: () -> Unit,"""),
    ("""                            DropdownMenuItem(text = { Text("中断的任务") },""",
     """                            DropdownMenuItem(text = { Text("连接尼康相机") },
                                onClick = { moreExpanded = false; onOpenCameraLink() })
                            DropdownMenuItem(text = { Text("中断的任务") },""")
])
print("DONE")
