# Manga Translator

Status: Phase 3 (deteksi teks dan OCR). Model detektor: comic-text-detector (GPL-3.0). Phase 4: terjemahan Gemini atau Google GTX (API key diisi di Settings). Phase 5: teks asli dihapus dan terjemahan ditulis di gambar. Phase 6: reader dengan zoom dan lompat halaman. Reader terjemahan, dan reader belum ada.

## Build
    git init -b main && git add . && git commit -m "Phase 1"
    git remote add origin <URL_REPO> && git push -u origin main
APK ada di tab Actions > run terbaru > Artifacts.

## Signing (opsional)
    keytool -genkeypair -v -keystore release.jks -alias manga -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 release.jks
Isi GitHub Secrets: ANDROID_KEYSTORE_BASE64, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, ANDROID_KEY_PASSWORD.
Tanpa secrets, APK release tidak ditandatangani (tidak bisa diinstal); pakai APK debug.

Gemini API key: diatur di Settings mulai Phase 4.
