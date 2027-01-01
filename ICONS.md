# Streambert Fire TV Icon Guide

This document describes the launcher‑icon assets required for a Fire TV (Android TV) build of Streambert using Capacitor.

## Required icon files

Place the following files under `android/app/src/main/res/`.  All filenames are **exact** – Android’s build system expects these names.

| File | Folder (density) | Recommended pixel size* |
|------|------------------|------------------------|
| `ic_launcher.png` | `mipmap-mdpi/` | **48 × 48** |
| `ic_launcher.png` | `mipmap-hdpi/` | **72 × 72** |
| `ic_launcher.png` | `mipmap-xhdpi/` | **96 × 96** |
| `ic_launcher.png` | `mipmap-xxhdpi/` | **144 × 144** |
| `ic_launcher.png` | `mipmap-xxxhdpi/` | **192 × 192** (optional) |
| `ic_launcher_round.png` *(optional, for Settings view)* | `mipmap-mdpi/` | **48 × 48** |
| `ic_launcher_round.png` | `mipmap-hdpi/` | **72 × 72** |
| `ic_launcher_round.png` | `mipmap-xhdpi/` | **96 × 96** |
| `ic_launcher_round.png` | `mipmap-xxhdpi/` | **144 × 144** |
| `ic_launcher_foreground.xml` | `drawable/` | Adaptive‑icon foreground (48 dp vector). |
| `ic_launcher_background.xml` | `drawable/` | Adaptive‑icon background (solid colour or vector). |

\* *dp → px conversion*: mdpi is the baseline (1 dp = 1 px). hdpi = 1.5 × mdpi, xhdpi = 2 × mdpi, xxhdpi = 3 × mdpi, xxxhdpi = 4 × mdpi. The pixel sizes above are the **exact pixel dimensions** you put in each folder; Android will scale them for the device density.

## Where the files live (after `npx capacitor sync android`)

```
android/app/src/main/res/
├─ mipmap-mdpi/          ic_launcher.png , ic_launcher_round.png (optional)
├─ mipmap-hdpi/          ic_launcher.png , ic_launcher_round.png (optional)
├─ mipmap-xhdpi/         ic_launcher.png , ic_launcher_round.png (optional)
├─ mipmap-xxhdpi/        ic_launcher.png , ic_launcher_round.png (optional)
├─ mipmap-xxxhdpi/       ic_launcher.png (optional)
├─ mipmap-anydpi-v26/    ic_launcher.xml  (auto‑generated wrapper – keep it)
├─ drawable/             ic_launcher_foreground.xml , ic_launcher_background.xml
└─ AndroidManifest.xml   references @mipmap/ic_launcher (and @mipmap/ic_launcher_round if you provide a round version)
```

## Adaptive‑icon explanation (Android 8 +)

Starting with API 26 the system uses **adaptive icons**. The OS masks the foreground layer with a variety of shapes (circles, rounded squares, etc.). You only need to supply:

| Layer | File | What it does |
|-------|------|--------------|
| **Foreground** | `ic_launcher_foreground.xml` (vector) or `ic_launcher_foreground.png` (PNG) | The part of the icon that the system will shape. Keep it **centered** and **within a 48 dp circle**. |
| **Background** | `ic_launcher_background.xml` (vector) or a solid‑color resource | The uniform circle behind the foreground. If you omit it, the system uses the theme’s default background. |

### Minimal vector foreground (`ic_launcher_foreground.xml`)

```xml
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="48dp"
    android:height="48dp"
    android:viewportWidth="48"
    android:viewportHeight="48">
  <path
      android:fillColor="#FFFFFFFF"
      android:pathData="M24,24m-20,0a20,20 0 1,1 40,0a20,20 0 1,1 -40,0"/>
</vector>
```

### Minimal background (`ic_launcher_background.xml`)

```xml
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="oval">
    <solid android:color="#FF6200BB"/>   <!-- choose any colour you like -->
</shape>
```

Place both files in `android/app/src/main/res/drawable/`. The manifest already references `android:icon="@mipmap/ic_launcher"`; the system will automatically pick up the adaptive layers.

## Quick “copy‑and‑paste” set‑up

1. **Create the PNGs** (48 px, 72 px, 96 px, 144 px, 192 px) and round versions (same sizes, but with rounded corners if desired).  
2. **Copy them into the Android folders** (overwrite the default Capacitor icons):

   ```bash
   cp my-icon-48.png   android/app/src/main/res/mipmap-mdpi/ic_launcher.png
   cp my-icon-72.png   android/app/src/main/res/mipmap-hdpi/ic_launcher.png
   cp my-icon-96.png   android/app/src/main/res/mipmap-xhdpi/ic_launcher.png
   cp my-icon-144.png  android/app/src/main/res/mipmap-xxhdpi/ic_launcher.png
   cp my-icon-192.png  android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png   # optional

   # Optional round version:
   cp my-icon-round-48.png   android/app/src/main/res/mipmap-mdpi/ic_launcher_round.png
   cp my-icon-round-72.png   android/app/src/main/res/mipmap-hdpi/ic_launcher_round.png
   # …repeat for the other densities if you want a round icon.
   ```

3. **Add the adaptive‑icon XML files**:

   ```bash
   cat > android/app/src/main/res/drawable/ic_launcher_foreground.xml <<'EOF'
   <vector xmlns:android="http://schemas.android.com/apk/res/android"
       android:width="48dp" android:height="48dp"
       android:viewportWidth="48" android:viewportHeight="48">
     <path android:fillColor="#FFFFFFFF"
           android:pathData="M24,24m-20,0a20,20 0 1,1 40,0a20,20 0 1,1 -40,0"/>
   </vector>
   EOF

   cat > android/app/src/main/res/drawable/ic_launcher_background.xml <<'EOF'
   <shape xmlns:android="http://schemas.android.com/apk/res/android"
       android:shape="oval">
       <solid android:color="#FF6200BB"/>   <!-- any colour -->
   </shape>
   EOF
   ```

4. **Rebuild the APK** (via the GitHub Action or locally):

   ```bash
   ./gradlew assembleDebug --no-daemon
   # The resulting APK is at
   android/app/build/outputs/apk/debug/streambert-tv.apk
   ```

   The new icon will appear on the Fire TV home screen.

## Tips

- **Keep the design simple** and high‑contrast; TV icons are viewed from a distance.
- **Avoid fine details smaller than ~12 dp**; they’ll be lost on a TV screen.
- If you already have a brand logo (e.g., the `public/icon.png` used for the Electron build), just resize it to the sizes above and replace the files.
- After you add or change icons, **run `npx capacitor sync android`** again so the assets are copied into the Android project.

---

**That's it!** Once the files are in place and the APK is rebuilt, Streambert on Fire TV will display your custom launcher icon instead of the default Capacitor “C”.  
If you need any help generating the assets or tweaking the workflow, just let me know. Happy streaming!