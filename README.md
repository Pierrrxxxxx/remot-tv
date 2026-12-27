# Remot TV v1.0.0

Aplikasi Android (Kotlin) untuk mengendalikan Android TV 7+ **tanpa root dan tanpa ADB**.

Dua modul dalam satu repo:

| Modul | APK rilis | Fungsi |
|---|---|---|
| `tv` | `remot-tv.apk` | Penerima di Android TV: HTTP server lokal, grid aplikasi D-pad, AccessibilityService untuk force stop, overlay progres, pengecualian, update checker |
| `phone` | `remot-phone.apk` | Remote di HP: NSD discovery, pairing PIN, "Terakhir terhubung", daftar aplikasi, Buka/Tutup/Tutup Semua, Home, Back, volume, batalkan penutupan, update checker |

Semua build dilakukan lewat **GitHub Actions**. Jangan jalankan Gradle di lokal.

---

## Fitur

### TV (`tv`)

**Layar utama (landscape 16:9, D-pad):**
- Kiri (~70%): judul kecil, satu baris tombol ringkas, grid aplikasi `RecyclerView` yang mengisi sisa tinggi dan bisa di-scroll.
  - Kartu grid: sudut 12dp, jarak 8dp, tinggi 64dp, ikon 40dp tanpa kotak latar, checkbox 24dp, fokus border 2dp yang tidak terpotong, kartu tercentang memakai warna berbeda.
  - Tombol: **Tutup Terpilih (N)** (utama), **Tutup Semua** (bahaya, dengan dialog konfirmasi), **Tampilkan Semua / Hanya Running**, **Muat Ulang**, **Pengecualian (N)**.
- Kanan (~30%): panel info sekunder ringkas — nama TV, alamat IP:port, PIN lebih kecil + tombol **PIN Baru**, status **Aksesibilitas**, status **Akses penggunaan**, dan **Cek update**.
  - Tombol **Aktifkan Aksesibilitas** hanya tampil bila layanan belum aktif; tombol **Pengaturan Usage Access** hanya tampil bila izin belum aktif.
  - Panel dibungkus ScrollView sehingga tidak terpotong di layar 960x540 dp.
- Immersive fullscreen sticky (dipasang lagi saat window kembali fokus), layout mengisi seluruh layar dan menangani insets system bar + notch. Grid dan panel kanan memanjang sampai bawah dengan `clipToPadding=false`, panel kanan bisa di-scroll, item terakhir selalu terlihat utuh.
- Immersive fullscreen sticky (dipasang lagi saat window kembali fokus), layout mengisi seluruh layar dan menangani insets system bar + notch. Grid dan panel kanan memanjang sampai bawah dengan `clipToPadding=false`, panel kanan bisa di-scroll, item terakhir selalu terlihat utuh.
- Fokus D-pad terlihat jelas (border terang) dan berpindah dari baris tombol ke grid dan ke panel kanan. Fokus awal di tombol utama.

**Force stop otomatis (`ForceStopService`, AccessibilityService):**
1. Membuka halaman **Info aplikasi** (`ACTION_APPLICATION_DETAILS_SETTINGS`).
2. Mencari tombol **Force stop** (teks Inggris & Indonesia; resource id `force_stop_button`).
3. Tombol nonaktif = aplikasi sudah berhenti → dihitung berhasil dan dilewati.
4. Klik Force stop, lalu klik **OK/Ya/Oke** di dialog bila muncul.
5. Selama berjalan, overlay `TYPE_ACCESSIBILITY_OVERLAY` + `FLAG_NOT_FOCUSABLE` menampilkan `Menutup 3 dari 14: nama`.
6. Batal lewat tombol **Back** di remote TV (service menangkap `KEYCODE_BACK` via `flagRequestFilterKeyEvents`) atau lewat tombol **Batalkan penutupan** dari HP (`POST /api/cancel`).
7. Setelah selesai/dibatalkan, Remot TV dibuka kembali dan menampilkan jumlah berhasil/gagal, lalu daftar dimuat ulang.

**Pengecualian Tutup Semua (`Exclusions`):**
- Daftar aplikasi yang tidak ikut **Tutup Semua** (dari TV maupun `/api/close_all`), tersimpan permanen di SharedPreferences.
- Dikelola lewat tombol **Pengecualian (N)** di layar TV (dialog multi-pilih, D-pad) atau `POST /api/exceptions`.

**Daftar aplikasi (`AppRepository.kt`):**
- Default hanya aplikasi yang kemungkinan berjalan (membuang `FLAG_STOPPED`).
- "Aktif" = package muncul di `ActivityManager.getRunningServices`.
- Diurutkan berdasarkan `UsageStatsManager` (7 hari) bila izin Usage Access tersedia; fallback "Aktif" lalu nama.
- Selalu dikecualikan dari daftar, **Tutup Semua**, dan API: **Remot TV sendiri**, launcher/home, keyboard/IME, aplikasi sistem, CetusPlay.

**Server (`RemoteService`, foreground service):**
- HTTP server port 8080 (fallback port acak), didaftarkan via NSD `_remotetv._tcp.`.
- PIN 6 digit, dirotasi otomatis setelah pairing berhasil.
- Token pairing disimpan di SharedPreferences (`remot_tv_tokens`), jadi tetap berlaku setelah aplikasi TV atau TV direstart walau PIN berganti.
- Rate limit PIN: 5 percobaan salah → terkunci 30 detik (HTTP 429).
- Semua endpoint selain `/api/ping` dan `/api/pair` wajib header `X-Auth-Token`.

**Update checker (`UpdateChecker`):**
- Cek `https://api.github.com/repos/Pierrrxxxxx/remot-tv/releases/latest` tanpa token.
- Otomatis maksimal sekali sehari + tombol manual **Cek update**.
- Membandingkan versi, mengunduh aset `remot-tv.apk`, memasang lewat **FileProvider** dengan konfirmasi user.
- Android 7 (API 24–25): langsung ke package installer. Android 8+: meminta izin `REQUEST_INSTALL_PACKAGES` lewat halaman "Install unknown apps".
- Kegagalan jaringan/rate limit ditangkap dan ditampilkan sebagai pesan, tidak crash. Jika rilis belum ada (HTTP 404), ditampilkan "Belum ada rilis".

**Auto-start service** setelah reboot / update aplikasi (`BootReceiver`).

### HP (`phone`)

- **NSD discovery** otomatis + input IP manual (tanpa port = 8080).
- **Terakhir terhubung**: TV yang pernah terhubung (nama, IP, token pairing) disimpan; sekali ketuk langsung konek tanpa PIN, ada tombol ✕ untuk hapus.
- **Token tetap berlaku** setelah TV/aplikasi TV direstart atau PIN berganti.
- Jika IP TV berubah, HP mencari ulang TV **berdasarkan nama lewat NSD**, menyimpan alamat baru, lalu konek dengan token yang sama. Jika token ditolak (401), HP meminta PIN.
- Layar remote: Home, Kembali, volume (− / Bisukan / +), **Tutup semua aplikasi**, **Batalkan penutupan** (muncul saat force stop berjalan), daftar aplikasi dengan tombol **Buka** dan **✕**, filter **Hanya berjalan**, **Muat ulang**, dan **Ganti TV**.
- Setelah perintah tutup, HP memantau `GET /api/state` sampai antrean selesai lalu memuat ulang daftar.
- **Cek update** otomatis sekali sehari + tombol manual; mengunduh `remot-phone.apk` dan memasang lewat FileProvider.

---

## Arsitektur singkat

```
HP (phone)                               TV (tv)
┌─────────────────────┐                 ┌──────────────────────────────┐
│ NSD Discovery        │  mDNS           │ RemoteService (foreground)   │
│ Terakhir terhubung   │◄───────────────►│  HTTP server :8080 (atau     │
│ TvClient (HTTP JSON) │  X-Auth-Token   │  port acak)                  │
│  - PIN → token       │───────────────► │  /api/ping  /api/pair        │
│  - daftar aplikasi   │                 │  /api/apps  /api/state       │
│  - aksi/close/cancel │                 │  /api/action  /api/close     │
└─────────────────────┘                 │  /api/close_all  /api/cancel │
                                        │  /api/exceptions             │
                                        │        │                     │
                                        │        ▼                     │
                                        │ ForceStopService             │
                                        │ (AccessibilityService +      │
                                        │  overlay progres)            │
                                        └──────────────────────────────┘
```

### Endpoint HTTP

| Method | Path | Auth | Body | Keterangan |
|---|---|---|---|---|
| GET | `/api/ping` | – | – | Info TV, nama, port |
| POST | `/api/pair` | PIN | `{"pin":"123456"}` | Mengembalikan `{"ok":true,"token":"..."}`; PIN dirotasi. 5x salah → 429 terkunci 30 detik |
| GET | `/api/apps` | Token | – | Daftar default (hanya yang kemungkinan berjalan). Field: `package`, `label`, `active`, `stopped`, `lastUsed` |
| GET | `/api/apps?all=1` | Token | – | Semua aplikasi (tetap mengecualikan Remot TV, launcher, keyboard, sistem, CetusPlay) |
| GET | `/api/state` | Token | – | `{"ok":true,"busy":false,"accessibility":true,"progress":"Menutup 3 dari 14: nama","closedOk":3,"closedFail":0}` |
| POST | `/api/action` | Token | `{"action":"home\|back\|volume_up\|volume_down\|mute\|open","package":"..."}` | Aksi navigasi/volume/buka aplikasi |
| POST | `/api/close` | Token | `{"package":"..."}` | Antrean force stop satu aplikasi (menolak package Remot TV sendiri) |
| POST | `/api/close_all` | Token | – | Antrean force stop semua aplikasi berjalan, kecuali pengecualian dan Remot TV sendiri |
| POST | `/api/cancel` | Token | – | Batalkan antrean force stop yang sedang berjalan |
| GET | `/api/exceptions` | Token | – | Daftar package yang dikecualikan dari Tutup Semua |
| POST | `/api/exceptions` | Token | `{"package":"...","excluded":true}` | Tambah/hapus pengecualian |

Jika AccessibilityService belum aktif, endpoint `close`, `close_all`, dan `back` mengembalikan HTTP 409 dengan `code: accessibility_off`.

---

## Build & rilis lewat GitHub Actions

Workflow: `.github/workflows/build.yml`.
Trigger: push ke `main`, push tag `v*`, dan `workflow_dispatch`.

Langkah:
1. Checkout, JDK 17, Gradle 8.7.
2. Decode keystore dari secret `KEYSTORE_BASE64` ke file sementara runner.
3. `gradle :tv:assembleRelease :phone:assembleRelease --no-daemon` dengan R8 (`isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-android-optimize.txt` + `proguard-rules.pro`, `isDebuggable = false`). Ikon aplikasi TV dimuat async dengan cache `LruCache`.
4. Salin APK menjadi `remot-tv.apk` dan `remot-phone.apk`, lalu upload artifact `remot-tv-tv-apk` dan `remot-tv-phone-apk`.
5. Jika ref adalah tag `v*`: membuat/memperbarui **GitHub Release** dengan kedua APK sebagai aset (butuh `permissions: contents: write`; memakai `GITHUB_TOKEN` bawaan Actions, bukan token di APK).

### GitHub Secrets yang wajib diisi

| Secret | Isi |
|---|---|
| `KEYSTORE_BASE64` | File keystore `.jks` yang di-encode base64 (`base64 -w0 remot-tv.jks`) |
| `KEYSTORE_PASSWORD` | Password keystore |
| `KEY_ALIAS` | Alias key di keystore |
| `KEY_PASSWORD` | Password key (biasanya sama dengan password keystore) |

Keystore bersifat **tetap** dan **tidak pernah di-commit** (masuk `.gitignore`). Dengan keystore yang sama, APK baru bisa di-install sebagai update tanpa uninstall.

### Membuat rilis

```bash
git tag v1.0.0
git push origin v1.0.0
```

Workflow berjalan otomatis dan mengunggah `remot-tv.apk` + `remot-phone.apk` ke release `v1.0.0`. Update checker di aplikasi membaca release `latest` dari repo ini dan membandingkan `tag_name` dengan `versionName`.

Mengambil artifact manual: tab **Actions** → pilih run → **Artifacts**, atau `gh run download <run-id> -R Pierrrxxxxx/remot-tv`.

---

## Cara pakai

### 1. Siapkan TV
1. Install `remot-tv.apk` di Android TV.
2. Buka **Remot TV**.
3. Aktifkan aksesibilitas: panel kanan → **Aktifkan Aksesibilitas** → pilih **Remot TV — Kontrol Aplikasi**.
4. Kembali ke aplikasi. Status aksesibilitas menjadi "Aktif, siap menutup aplikasi".
5. Sorot aplikasi dengan D-pad, tekan **OK** untuk mencentang. Tekan **Tutup Terpilih (N)** atau **Tutup Semua** (konfirmasi dulu).
6. Opsional: **Pengecualian (N)** untuk memilih aplikasi yang tidak ikut Tutup Semua; **Pengaturan Usage Access** untuk urutan berdasarkan pemakaian.
7. Untuk mode remote dari HP, catat **nama TV**, **alamat IP:port**, dan **PIN** di panel kanan.

Selama force stop, overlay menampilkan progres. Tekan **Back** di remote TV untuk membatalkan. Setelah selesai, Remot TV terbuka lagi dengan ringkasan berhasil/gagal.

### 2. Siapkan HP
1. Install `remot-phone.apk` di HP.
2. Sambungkan HP dan TV ke Wi-Fi yang sama.
3. Buka **Remot TV** di HP. TV muncul otomatis via NSD; jika tidak, tekan **Cari Lagi** atau masukkan alamat TV manual lalu **Hubungkan**.
4. Pilih TV → masukkan 6 digit PIN dari layar TV → **Pasang**.
5. Berikutnya cukup ketuk entri di **Terakhir terhubung** untuk langsung konek tanpa PIN.
6. Saat force stop berjalan, tombol **Batalkan penutupan** muncul di layar remote.

---

## Keamanan

- PIN 6 digit dirotasi setiap pairing berhasil; 5 percobaan salah mengunci pairing 30 detik.
- Token sesi 48 hex acak, disimpan di TV (SharedPreferences) dan HP, wajib di header `X-Auth-Token` untuk semua endpoint operasional.
- Tidak ada token GitHub atau secret lain di dalam APK maupun riwayat git; secret hanya dipakai di runner Actions.
- Komunikasi hanya HTTP di jaringan lokal (LAN), tanpa TLS. Jangan buka port server ke internet.

---

## Catatan & troubleshooting

- **TV tidak ditemukan otomatis**: pastikan satu subnet Wi-Fi tanpa AP isolation. Gunakan input IP manual dengan alamat di layar TV.
- **PIN salah**: selalu ambil PIN terbaru dari layar TV. Setelah 5 kali salah, tunggu 30 detik.
- **Tombol Tutup gagal / "Aksesibilitas belum aktif"**: aktifkan ulang AccessibilityService di Pengaturan TV, lalu buka ulang aplikasi.
- **Daftar aplikasi kosong**: default hanya aplikasi tidak `FLAG_STOPPED`. Tekan **Tampilkan Semua**.
- **Urutan tidak berubah setelah Usage Access**: sebagian TV tidak punya menu Usage Access; aplikasi tetap memakai urutan default tanpa crash.
- **Force stop tidak berjalan di merek TV tertentu**: service mencocokkan teks Inggris/Indonesia dan resource id `force_stop_button`; jika gagal setelah 9 detik dihitung gagal dan antrean lanjut.
- **Overlay tidak muncul / Back tidak membatalkan**: pastikan layanan aksesibilitas diaktifkan ulang setelah update agar konfigurasi `flagRequestFilterKeyEvents` terbaca.
- **Gagal cek update**: offline atau kena rate limit GitHub (60 req/jam tanpa token) hanya menampilkan pesan; coba lagi nanti lewat tombol **Cek update**.
- **Android 8+ meminta izin pemasangan**: aktifkan "Allow from this source" untuk Remot TV di halaman yang terbuka, lalu cek update lagi.
- **Server berhenti setelah TV reboot**: `BootReceiver` mencoba menyalakan lagi, tetapi sebagian TV membatasi autostart; buka manual aplikasi Remot TV.
- **Port 8080 bentrok**: TV pindah ke port acak; gunakan alamat lengkap di layar TV (NSD membawa port yang benar).

---

## Struktur repo

```
remot-tv/
├─ .github/workflows/build.yml
├─ .gitignore
├─ README.md
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradle.properties
├─ tv/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/remottv/tv/
│     │  ├─ MainActivity.kt        (grid RecyclerView + panel sekunder + dialog pengecualian)
│     │  ├─ AppGridAdapter.kt      (kartu grid + fokus D-pad)
│     │  ├─ AppRepository.kt       (filter FLAG_STOPPED/Aktif/UsageStats + eksklusi)
│     │  ├─ Exclusions.kt          (pengecualian Tutup Semua, permanen)
│     │  ├─ RemoteService.kt       (HTTP server + NSD + token persisten)
│     │  ├─ ForceStopService.kt    (AccessibilityService + overlay + batal + hasil)
│     │  ├─ UpdateChecker.kt       (GitHub Releases + FileProvider)
│     │  ├─ ServerState.kt
│     │  └─ BootReceiver.kt
│     └─ res/...
└─ phone/
   ├─ build.gradle.kts
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/remottv/phone/
      │  ├─ MainActivity.kt        (scanner, Terakhir terhubung, remote, update)
      │  ├─ TvClient.kt
      │  └─ UpdateChecker.kt
      └─ res/...
```
