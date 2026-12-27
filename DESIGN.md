# Sonny Launcher — Desain & Daftar Fitur
Target: Huawei Mate X7 (EMUI 15 / Android 12, layar luar 6,49", layar dalam 8")
Konsep: tampilan Android 17 + fitur ala iOS 27, beban memori sangat kecil.

## Prinsip teknis
- Native Kotlin, Android Views (tanpa Compose), tanpa library pihak ketiga berat.
- minSdk 31 (Android 12), targetSdk 31 agar perilaku EMUI stabil.
- APK target < 5 MB; RAM target 30–60 MB; cold start < 300 ms.
- Ikon: dimuat ukuran target (96–144 px), cache LRU terbatas (~8 MB), decode di background thread.
- Blur kaca: dihitung sekali dari wallpaper (downscale + box blur), disimpan sebagai bitmap kecil; tidak ada blur real-time.
- Data layout: satu file JSON kecil per mode layar (cover/inner), tanpa database.
- Tidak ada service latar belakang; badge notifikasi via NotificationListenerService opsional (mati secara default).

## Dua mode foldable
- Cover (layar luar): grid 4 kolom, dock 4 ikon, widget stack di atas.
- Inner (layar dalam): grid 6–7 kolom, dock 6 ikon, panel widget kiri (opsional), layout tersimpan terpisah.
- Transisi lipat/buka: layout berganti berdasarkan lebar layar, tanpa restart proses.

## Fitur tahap 1 (MVP)
1. Home screen multi-halaman, drag & drop ikon, folder (termasuk folder besar 2x2).
2. Dock melayang kaca (Liquid Glass) dengan slider transparansi.
3. App drawer + App Library berkategori otomatis + pencarian aplikasi.
4. Ikon tanpa nama (toggle), ukuran ikon & grid bisa diatur.
5. Widget stack bawaan ringan: jam, tanggal, cuaca (data manual/terjadwal), baterai, kalender hari ini.
6. Gestur: swipe bawah = pencarian, swipe atas = drawer, ketuk dua kali = kunci layar (aksesibilitas), cubit = mode edit.
7. Mode edit: ganti wallpaper, tema kaca (terang/gelap/otomatis), bentuk ikon (kotak membulat/lingkaran/kaca).
8. Sembunyikan aplikasi, kunci folder dengan sidik jari (BiometricPrompt).
9. Badge notifikasi (opsional, izin terpisah).
10. Backup/restore layout ke file.
11. Wallpaper video pendek (MP4/WebM, saran 5–15 detik, maks 1080p): diputar sebagai latar home screen memakai MediaPlayer + TextureView/SurfaceView dengan hardware decoding, tanpa library video berat. Mode putar pilihan pengguna:
    - **Looping**: video berulang terus selama home screen terlihat.
    - **Sekali putar saat buka layar**: video diputar satu kali setiap layar dibuka/dibangunkan atau foldable dibuka, lalu berhenti di frame terakhir (atau frame pertama, bisa dipilih) sebagai gambar diam.
    - **Sekali putar saat masuk home**: diputar satu kali tiap kembali ke home screen, lalu diam.
    Hemat daya/memori: video pause otomatis saat aplikasi lain dibuka, layar mati, atau launcher tidak terlihat; frame diam disimpan sebagai bitmap kecil untuk latar kaca/blur; bitrate dan resolusi dibatasi saat impor (transcode opsional ke 720p bila file terlalu besar); wallpaper video terpisah untuk layar luar dan layar dalam.

## Fitur tahap 2
- Widget pihak ketiga (AppWidgetHost).
- Icon pack pihak ketiga.
- Dynamic Island tiruan untuk timer/musik (notifikasi media).
- Saran aplikasi pintar berdasarkan jam & frekuensi.
- Tema warna otomatis dari wallpaper (Material You tiruan).

## Batasan jujur
- App Bubbles Android 17, Siri AI, Dynamic Island asli: fitur sistem, tidak bisa dibuat launcher.
- Animasi gestur pulang EMUI bisa kurang mulus dengan launcher pihak ketiga; opsi tombol navigasi tersedia.
- Widget pihak ketiga adalah bagian terberat; masuk tahap 2 agar MVP tetap ringan.

## Anggaran memori (perkiraan)
- Proses + Views: 15–25 MB
- Cache ikon: maks 8 MB
- Bitmap wallpaper blur: 2–4 MB
- Wallpaper video (bila aktif): decoder hardware + buffer ±5–10 MB, hanya saat home screen terlihat
- Data aplikasi & layout: < 2 MB
- Total: ±30–40 MB saat idle di home screen.
