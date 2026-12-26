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
- **UI D-pad**: tombol `Aktifkan Aksesibilitas` (membuka pengaturan aksesibilitas), `Buat PIN Baru`, alamat IP:port, PIN besar, status server & aksesibilitas, dan panduan singkat.
- Auto-start service setelah reboot / update aplikasi (`BootReceiver`).

### HP (`phone`)
- Bahasa Indonesia, tombol besar, alur sederhana.
- **NSD discovery** otomatis mencari TV di Wi-Fi yang sama + **input IP manual** (mis. `192.168.1.10:8080`; tanpa port = `8080`).
- **Pairing sekali pakai**: masukkan PIN yang tampil di TV; token disimpan di HP sehingga berikutnya langsung terhubung.
- Daftar aplikasi yang bisa diluncurkan di TV, masing-masing dengan tombol besar **BUKA** dan **TUTUP**.
- Tombol **TUTUP SEMUA APLIKASI**.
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
| GET | `/api/apps` | Token | – | `{"ok":true,"apps":[{"package":"...","label":"..."}]}` |
| POST | `/api/action` | Token | `{"action":"home\|back\|volume_up\|volume_down\|mute\|open","package":"..."}` | Aksi navigasi/volume/buka aplikasi |
| POST | `/api/close` | Token | `{"package":"..."}` | Antrean force stop satu aplikasi |
| POST | `/api/close_all` | Token | – | Antrean force stop semua aplikasi yang punya launcher |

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

### 1. Siapkan TV
1. Install `tv-release.apk` di Android TV.
2. Buka aplikasi **Remot TV**.
3. Tekan **Aktifkan Aksesibilitas** (bisa dengan D-pad: arahkan fokus lalu tekan OK).
4. Pilih **Remot TV — Kontrol Aplikasi** → aktifkan.
5. Kembali ke aplikasi. Status aksesibilitas harus **AKTIF ✓**.
6. Catat **Alamat** (mis. `192.168.1.10:8080`) dan **PIN** 6 digit.

Jika tombol Force stop butuh konfirmasi, dialog **OK** akan ditekan otomatis oleh service.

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
- **Tombol Tutup gagal / status "Aksesibilitas belum aktif"**: aktifkan lagi AccessibilityService di Pengaturan TV, lalu buka ulang aplikasi TV.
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
│     │  ├─ MainActivity.kt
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
