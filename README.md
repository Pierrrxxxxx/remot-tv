# Remot TV

Aplikasi Android (Kotlin) untuk mengendalikan Android TV 7+ **tanpa root dan tanpa ADB**.

Dua modul dalam satu repo:

| Modul | Nama APK | Fungsi |
|---|---|---|
| `tv` | `tv-release.apk` | Penerima di Android TV: HTTP server lokal + AccessibilityService untuk force stop aplikasi |
| `phone` | `phone-release.apk` | Remote di HP: menemukan TV lewat NSD, pairing PIN sekali pakai, daftar aplikasi, tombol Buka/Tutup/Tutup Semua, Home, Back, volume |

Semua build dilakukan lewat **GitHub Actions**. Tidak perlu menjalankan Gradle di komputer/HP.

---

## Fitur

### TV (`tv`)
- **AccessibilityService** (`ForceStopService`) untuk force stop tanpa root:
  1. Membuka halaman **Info aplikasi** (`ACTION_APPLICATION_DETAILS_SETTINGS`).
  2. Mencari tombol **Force stop** (mendukung teks Inggris & Indonesia: `Force stop`, `Force close`, `Hentikan paksa`, `Paksa berhenti`, `Tutup paksa`).
  3. Jika tombol **nonaktif** (aplikasi sudah berhenti), langkah dilewati.
  4. Mengeklik Force stop, lalu mengeklik **OK/Ya/Oke** pada dialog konfirmasi.
  5. Kembali ke Home setelah antrean selesai.
- **Foreground service** (`RemoteService`) berisi HTTP server:
  - Port utama `8080`; jika bentrok otomatis memakai port acak (ditampilkan di layar TV).
  - Didaftarkan via **NSD** dengan tipe layanan `_remotetv._tcp.` agar HP bisa menemukan TV otomatis.
  - Dilindungi **PIN 6 digit**. PIN dirotasi otomatis setelah pairing berhasil (sekali pakai).
  - Token sesi disimpan di memori service; request selain pairing wajib memakai header `X-Auth-Token`.
  - Perlindungan brute force: 5 percobaan PIN salah → terkunci 30 detik.
- **Mode mandiri tanpa HP**: layar utama dua panel:
  - Panel kiri: daftar aplikasi yang kemungkinan berjalan lengkap dengan ikon, multi-select lewat D-pad (tekan OK untuk menandai `[✓]`), tombol **Tutup Terpilih (N)**, **Tutup Semua**, **Tampilkan Semua / Hanya Running**, **Izin Usage Access**, **Muat Ulang**.
  - Peringatan merah + tombol **Buka Pengaturan Aksesibilitas** selalu tampil bila AccessibilityService belum aktif.
  - Panel samping: nama TV, alamat IP:port, PIN 6 digit besar, tombol **Buat PIN Baru**, status aksesibilitas, tombol **Aktifkan Aksesibilitas**, status **Usage Access** (AKTIF/BELUM AKTIF), tombol **Buka Pengaturan Usage Access** (`Settings.ACTION_USAGE_ACCESS_SETTINGS`), dan panduan.
  - Manifest `tv` mendeklarasikan `android.permission.PACKAGE_USAGE_STATS` (izin khusus yang diberikan pengguna lewat halaman Usage Access, bukan dialog runtime). Jika halaman pengaturan itu tidak tersedia, aplikasi menampilkan pesan dan tidak crash.
- **Daftar aplikasi cerdas** (dipakai bersama oleh layar TV dan endpoint HP, lihat `AppRepository.kt`):
  - Default membuang paket dengan `ApplicationInfo.FLAG_STOPPED` (hanya yang kemungkinan berjalan).
  - Aplikasi ditandai **Aktif** jika package-nya muncul di `ActivityManager.getRunningServices`.
  - Diurutkan berdasarkan `UsageStatsManager` (7 hari terakhir) bila izin Usage Access tersedia; jika tidak tersedia, fallback ke "Aktif" lebih dulu lalu nama. Tidak pernah crash bila menu Usage Access tidak ada.
  - Selalu mengecualikan: Remot TV sendiri, launcher/home, keyboard/IME, aplikasi sistem (termasuk updated system app), dan CetusPlay.
  - Tombol **Tampilkan Semua / Hanya Running** menampilkan atau menyembunyikan aplikasi yang sedang berhenti.
  - Daftar dimuat ulang otomatis setelah antrean force stop selesai.
- Auto-start service setelah reboot / update aplikasi (`BootReceiver`).

### HP (`phone`)
- Bahasa Indonesia, tombol besar, alur sederhana.
- **NSD discovery** otomatis mencari TV di Wi-Fi yang sama + **input IP manual** (mis. `192.168.1.10:8080`; tanpa port = `8080`).
- **Pairing sekali pakai**: masukkan PIN yang tampil di TV; token disimpan di HP sehingga berikutnya langsung terhubung.
- Daftar aplikasi default hanya yang kemungkinan berjalan, dengan badge **Aktif** untuk yang terdeteksi di `getRunningServices`; tombol **Tampilkan Semua / Hanya Running** untuk melihat seluruh aplikasi.
- Masing-masing aplikasi punya tombol besar **BUKA** dan **TUTUP**.
- Tombol **TUTUP SEMUA APLIKASI**.
- Setelah perintah tutup, HP memantau `GET /api/state` sampai antrean force stop di TV selesai lalu otomatis memuat ulang daftar.
- Tombol **Home**, **Back**, **VOL −**, **Mute**, **VOL +**.
- Tombol **Muat Ulang Daftar** dan **Ganti TV**.

---

## Arsitektur singkat

```
HP (phone)                               TV (tv)
┌─────────────────────┐                 ┌──────────────────────────────┐
│ NSD Discovery        │  mDNS           │ RemoteService (foreground)   │
│ _remotetv._tcp.      │◄───────────────►│  HTTP server :8080 (atau     │
│                      │                 │  port acak)                  │
│ TvClient (HTTP JSON) │───────────────► │  /api/ping                   │
│  - PIN → token       │  X-Auth-Token   │  /api/pair                   │
│  - daftar aplikasi   │                 │  /api/apps                   │
│  - aksi/close        │                 │  /api/action                 │
└─────────────────────┘                 │  /api/close  /api/close_all  │
                                        │        │                     │
                                        │        ▼                     │
                                        │ ForceStopService             │
                                        │ (AccessibilityService)       │
                                        └──────────────────────────────┘
```

### Endpoint HTTP

| Method | Path | Auth | Body | Keterangan |
|---|---|---|---|---|
| GET | `/api/ping` | – | – | Info TV & port |
| POST | `/api/pair` | PIN | `{"pin":"123456"}` | Mengembalikan `{"ok":true,"token":"..."}`; PIN langsung dirotasi |
| GET | `/api/apps` | Token | – | Daftar default: hanya yang kemungkinan berjalan. Field: `package`, `label`, `active`, `stopped`, `lastUsed` |
| GET | `/api/apps?all=1` | Token | – | Daftar semua aplikasi (tetap mengecualikan Remot TV, launcher, keyboard, aplikasi sistem, CetusPlay) |
| GET | `/api/state` | Token | – | `{"ok":true,"busy":false,"accessibility":true}` — status antrean force stop |
| POST | `/api/action` | Token | `{"action":"home\|back\|volume_up\|volume_down\|mute\|open","package":"..."}` | Aksi navigasi/volume/buka aplikasi |
| POST | `/api/close` | Token | `{"package":"..."}` | Antrean force stop satu aplikasi |
| POST | `/api/close_all` | Token | – | Antrean force stop semua aplikasi yang kemungkinan berjalan (yang punya launcher) |

Jika AccessibilityService belum aktif, endpoint `close`, `close_all`, dan `back` mengembalikan HTTP 409 dengan `code: accessibility_off`.

---

## Build lewat GitHub Actions

Workflow: `.github/workflows/build.yml` (trigger: push ke `main` dan `workflow_dispatch`).

Langkah workflow:
1. Checkout, JDK 17, Gradle 8.7 (via `gradle/actions/setup-gradle`).
2. Decode keystore dari secret `KEYSTORE_BASE64` ke file sementara runner.
3. `gradle :tv:assembleRelease :phone:assembleRelease --no-daemon`.
4. Upload dua artifact: **`remot-tv-tv-apk`** dan **`remot-tv-phone-apk`**.

### GitHub Secrets yang wajib diisi

| Secret | Isi |
|---|---|
| `KEYSTORE_BASE64` | File keystore `.jks` yang di-encode base64 (`base64 -w0 remot-tv.jks`) |
| `KEYSTORE_PASSWORD` | Password keystore |
| `KEY_ALIAS` | Alias key di keystore |
| `KEY_PASSWORD` | Password key (biasanya sama dengan password keystore) |

Keystore bersifat **tetap** dan **tidak pernah di-commit** (sudah masuk `.gitignore`). Dengan keystore yang sama, APK baru bisa di-install sebagai update tanpa uninstall.

> **Penting:** simpan backup file keystore dan password-nya di tempat aman. Jika keystore hilang, APK dengan `applicationId` yang sama tidak bisa di-update lagi.

### Mengambil hasil build

- Web: tab **Actions** → pilih workflow run → bagian **Artifacts** → unduh `remot-tv-tv-apk` dan `remot-tv-phone-apk`.
- CLI: `gh run download <run-id> -R <owner>/remot-tv`.

Buka zip artifact, lalu install APK-nya di perangkat (TV: `tv-release.apk`, HP: `phone-release.apk`).

---

## Cara pakai

### 1. Siapkan TV (bisa dipakai mandiri tanpa HP)
1. Install `tv-release.apk` di Android TV.
2. Buka aplikasi **Remot TV**.
3. Jika muncul peringatan merah di panel kiri, tekan **Buka Pengaturan Aksesibilitas** (atau **Aktifkan Aksesibilitas** di panel samping) → pilih **Remot TV — Kontrol Aplikasi** → aktifkan.
4. Kembali ke aplikasi. Status aksesibilitas di panel samping harus **AKTIF ✓** dan peringatan hilang.
5. Di panel kiri, daftar aplikasi yang kemungkinan berjalan tampil dengan ikon dan badge **Aktif**.
6. Sorot aplikasi dengan D-pad, tekan **OK** untuk memilih (`[✓]`). Tekan **Tutup Terpilih (N)** untuk menutup yang dipilih, atau **Tutup Semua** untuk menutup semuanya.
7. **Tampilkan Semua** menampilkan aplikasi yang sedang berhenti; **Izin Usage Access** (opsional) membuka pengaturan izin pemakaian agar urutan berdasarkan pemakaian terakhir.
8. Untuk mode remote dari HP, catat **Alamat** (mis. `192.168.1.10:8080`) dan **PIN** 6 digit di panel samping.

Jika tombol Force stop butuh konfirmasi, dialog **OK** akan ditekan otomatis oleh service. Setelah antrean selesai, daftar di layar TV otomatis dimuat ulang.

### 2. Siapkan HP
1. Install `phone-release.apk` di HP.
2. Sambungkan HP dan TV ke Wi-Fi yang sama.
3. Buka aplikasi **Remot TV**. TV akan muncul otomatis di daftar (NSD). Jika tidak muncul, tekan **Cari Lagi** atau ketik alamat TV di kolom manual lalu **Hubungkan**.
4. Pilih TV → masukkan 6 digit PIN dari layar TV → **Pasang**.
5. Setelah terpasang, Anda masuk ke layar remote:
   - **BUKA** / **TUTUP** per aplikasi
   - **TUTUP SEMUA APLIKASI**
   - **Home**, **Back**, **VOL −**, **Mute**, **VOL +**
   - **Muat Ulang Daftar**, **Ganti TV**

Pairing hanya sekali per TV (token disimpan di HP). Jika TV di-reset atau token tidak valid, HP akan meminta PIN lagi. PIN di TV berganti setiap kali pairing berhasil; lihat layar TV untuk PIN terbaru.

---

## Catatan & troubleshooting

- **TV tidak ditemukan otomatis**: pastikan kedua perangkat satu subnet Wi-Fi dan router tidak mengisolasi klien (AP isolation / guest network). Gunakan input IP manual dengan alamat yang tampil di layar TV.
- **PIN salah**: PIN berganti setelah pairing berhasil. Selalu ambil PIN terbaru dari layar TV. Setelah 5 kali salah, tunggu 30 detik.
- **Tombol Tutup gagal / status "Aksesibilitas belum aktif"**: aktifkan lagi AccessibilityService di Pengaturan TV (peringatan merah di layar TV punya tombol langsung ke pengaturan), lalu buka ulang aplikasi TV.
- **Daftar aplikasi kosong**: default hanya menampilkan aplikasi yang tidak berstatus `FLAG_STOPPED`. Tekan **Tampilkan Semua** / **Hanya Running** untuk melihat seluruh aplikasi non-sistem.
- **Urutan tidak berubah setelah Izin Usage Access**: di sebagian TV menu Usage Access tidak tersedia; aplikasi tetap berjalan dengan urutan default (Aktif lebih dulu, lalu nama) tanpa crash. Setelah memberi izin, kembali ke aplikasi dan tekan **Muat Ulang**.
- **Aplikasi "Aktif" tidak terdeteksi di Android 8+**: `ActivityManager.getRunningServices` dibatasi sistem untuk service milik sendiri di Android 8+, sehingga badge Aktif paling akurat di Android TV 7. Daftar default tetap menyaring `FLAG_STOPPED`.
- **Force stop tidak berjalan di merek TV tertentu**: beberapa vendor mengganti teks tombol atau struktur halaman Info aplikasi. Service mencocokkan teks Inggris/Indonesia dan resource id `force_stop_button`; jika tetap gagal, langkah dilewati setelah 9 detik dan antrean lanjut.
- **Server berhenti setelah TV reboot**: `BootReceiver` mencoba menyalakan service lagi, tetapi sebagian TV membatasi autostart aplikasi pihak ketiga. Buka manual aplikasi Remot TV bila perlu.
- **Port 8080 bentrok**: TV otomatis pindah ke port acak; gunakan alamat lengkap yang tampil di layar TV (NSD selalu membawa port yang benar).
- **HTTP cleartext**: komunikasi hanya di jaringan lokal (LAN) dan TV tidak memakai TLS. Jangan buka port server ke internet.
- **Tidak ada build lokal**: jangan jalankan `gradle` di mesin ini; semua build lewat GitHub Actions.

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
│     │  ├─ MainActivity.kt        (daftar running + multi-select D-pad + panel samping)
│     │  ├─ AppRepository.kt       (filter FLAG_STOPPED/Aktif/UsageStats + eksklusi)
│     │  ├─ RemoteService.kt       (HTTP server + NSD + foreground)
│     │  ├─ ForceStopService.kt    (AccessibilityService)
│     │  ├─ ServerState.kt
│     │  └─ BootReceiver.kt
│     └─ res/...
└─ phone/
   ├─ build.gradle.kts
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/remottv/phone/
      │  ├─ MainActivity.kt
      │  └─ TvClient.kt
      └─ res/...
```
