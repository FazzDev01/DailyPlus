# Menu Harian (APK mandiri)

Alarm, Timer, Catatan, Cuaca (lokasi HP + prediksi besok), dan Downloader
YouTube / TikTok / Facebook / Instagram. Mesin yt-dlp + ffmpeg ada DI DALAM APK,
jadi tidak perlu Termux.

## Build APK lewat GitHub Actions
1. Buat repo baru di GitHub, upload SEMUA isi folder ini (termasuk folder .github).
2. Buka tab **Actions**, workflow **Build APK** jalan otomatis (atau Run workflow).
3. Setelah hijau, buka run-nya, bagian **Artifacts**, unduh **MenuHarian-apk**.
4. Ekstrak zip-nya, install `app-debug.apk` di HP (izinkan install dari sumber tidak dikenal).

## Catatan
- Hasil unduhan masuk ke folder `Download/MenuHarian`.
- Kalau unduhan mendadak gagal (YouTube berubah), tekan **Perbarui mesin unduh** di layar Downloader.
- minSdk 29 (Android 10+). Hanya arm64; untuk HP 32-bit tambah `"armeabi-v7a"` di `abiFilters` (app/build.gradle.kts).
- Tampilan ada di `app/src/main/assets/index.html`.
