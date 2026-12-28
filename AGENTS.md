# AGENTS.md — Remot TV

Panduan untuk semua agent yang bekerja di repo ini. Baca dulu sebelum mengubah apa pun.

## Tujuan aplikasi

Remot TV adalah aplikasi Android (Kotlin) untuk mengendalikan Android TV 7+ **tanpa root dan tanpa ADB**.

- Modul `tv` (`remot-tv.apk`, `com.remottv.tv`): penerima di TV. Foreground service berisi HTTP server lokal yang dilindungi PIN pairing + token, didaftarkan lewat NSD `_remotetv._tcp.`. `AccessibilityService` (`ForceStopService`) membuka halaman Info aplikasi, menekan **Force stop** lalu **OK**, melewati aplikasi yang tombolnya nonaktif. UI TV memakai grid aplikasi D-pad, bisa dipakai mandiri tanpa HP.
- Modul `phone` (`remot-phone.apk`, `com.remottv.phone`): remote di HP. Menemukan TV via NSD (ada input IP manual), pairing PIN sekali pakai, menyimpan "Terakhir terhubung", daftar aplikasi dengan tombol Buka/Tutup/Tutup Semua, Home/Back/volume, batalkan penutupan, dan cek update.

Semua UI berbahasa Indonesia.

## Struktur repo

```
remot-tv/
├─ .github/workflows/build.yml   # build release TV+phone, artifact, release saat tag v*
├─ build.gradle.kts              # plugin AGP 8.5.2, Kotlin 1.9.24
├─ settings.gradle.kts           # include(":tv", ":phone")
├─ gradle.properties
├─ AGENTS.md                     # file ini
├─ HANDOFF.md                    # catatan serah-terima antar agent
├─ README.md                     # dokumentasi fitur, build, cara pakai
├─ tv/
│  ├─ build.gradle.kts
│  ├─ proguard-rules.pro
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/remottv/tv/
│     │  ├─ MainActivity.kt        # UI TV (grid RecyclerView + panel kanan) + logic layar
│     │  ├─ AppGridAdapter.kt      # kartu grid, fokus D-pad, update ikon async
│     │  ├─ AppRepository.kt       # filter FLAG_STOPPED/Aktif/UsageStats/eksklusi + AppIconCache
│     │  ├─ Exclusions.kt          # daftar pengecualian Tutup Semua (SharedPreferences)
│     │  ├─ RemoteService.kt       # HTTP server :8080/port acak, NSD, PIN, token persisten
│     │  ├─ ForceStopService.kt    # AccessibilityService, overlay progres, batal, hasil
│     │  ├─ UpdateChecker.kt       # GitHub Releases API + unduh + install FileProvider
│     │  ├─ ServerState.kt         # state global service <-> activity
│     │  └─ BootReceiver.kt        # auto-start service setelah boot/update
│     └─ res/                      # colors, themes, strings, drawable, xml (accessibility, file_paths)
└─ phone/
   ├─ build.gradle.kts
   ├─ proguard-rules.pro
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/remottv/phone/
      │  ├─ MainActivity.kt        # scanner, Terakhir terhubung, layar remote, update
      │  ├─ TvClient.kt            # HTTP JSON client ke TV
      │  └─ UpdateChecker.kt       # versi phone (salinan, package berbeda)
      └─ res/
```

## Cara build

**Build HANYA lewat GitHub Actions. Jangan pernah menjalankan Gradle/gradlew di lokal** (termasuk lewat MCP/terminal).

```bash
# build manual di branch aktif
gh workflow run build.yml --ref feat/tv-mockup-ui
RUN=$(gh run list --branch feat/tv-mockup-ui --limit 1 --json databaseId --jq '.[0].databaseId')
gh run watch "$RUN" --exit-status
gh run view "$RUN" --log-failed | grep -E "e: |error:|Unresolved|FAILED"

# ambil artifact
gh run download "$RUN" -n remot-tv-tv-apk -D /tmp/opencode/apk/tv
gh run download "$RUN" -n remot-tv-phone-apk -D /tmp/opencode/apk/phone

# rilis (hanya setelah disetujui user)
git tag v1.0.0 && git push origin v1.0.0
```

- Workflow `.github/workflows/build.yml` trigger: push ke `main`, push tag `v*`, `workflow_dispatch`.
- JDK 17, Gradle 8.7, AGP 8.5.2, Kotlin 1.9.24, compileSdk/targetSdk 34, minSdk 24.
- Keystore di-decode dari secret `KEYSTORE_BASE64` ke file sementara runner; password/alias dari `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Jangan pernah menaruh keystore/password/token di repo atau riwayat git.
- Nama artifact/asset rilis **wajib** `remot-tv.apk` dan `remot-phone.apk` karena `UpdateChecker` mencocokkan nama itu.
- Tag `v*` → `gh release create/upload` dengan `GITHUB_TOKEN` bawaan (`permissions: contents: write`).

## Keputusan desain

- **Kotlin + View/XML programmatic**, bukan Compose/WebView. Dependency minimal: `core-ktx:1.13.1`, `appcompat:1.7.0`, `recyclerview:1.3.2` (TV).
- **HTTP server buatan sendiri** (`ServerSocket` + `org.json`), tanpa library eksternal. Port 8080 diutamakan, fallback port acak; NSD membawa port sebenarnya.
- **Keamanan**: PIN 6 digit dirotasi setelah pairing sukses, 5x salah → HTTP 429 terkunci 30 detik; token 48 hex disimpan di TV (`remot_tv_tokens`) dan dikirim lewat header `X-Auth-Token`; semua endpoint kecuali `/api/ping` dan `/api/pair` wajib token. HTTP polos hanya untuk LAN. Tidak ada token/secret di APK.
- **Token persisten** di TV agar HP tetap terhubung setelah TV/aplikasi restart atau PIN berganti.
- **Daftar aplikasi**: default membuang `FLAG_STOPPED`; "Aktif" dari `ActivityManager.getRunningServices`; urut berdasarkan `UsageStatsManager` (7 hari) bila izin Usage Access ada, fallback tanpa crash. Remot TV sendiri, launcher, keyboard, aplikasi sistem, dan CetusPlay selalu dikecualikan dari daftar, Tutup Semua, API, dan antrean force stop.
- **Pengecualian Tutup Semua** (`Exclusions`) disimpan permanen di SharedPreferences `remot_tv_settings`; dikelola dari dialog TV atau `POST /api/exceptions`.
- **Force stop via Accessibility** dengan polling node teks Inggris/Indonesia + resource id `force_stop_button`; tombol nonaktif dianggap sudah berhenti. Overlay `TYPE_ACCESSIBILITY_OVERLAY` + `FLAG_NOT_FOCUSABLE`, batal lewat Back atau `POST /api/cancel`, hasil dikirim balik ke `MainActivity` via extra `closed_ok/closed_fail/closed_cancelled`.
- **UI TV** mengikuti palet mockup gelap-cokelat (`colors.xml`: bg `#19120E`, panel `#281E19`, accent `#E9BDA4`), grid `RecyclerView` + `GridLayoutManager` span 2–4, panel kanan `ScrollView` (bobot 0.62 vs kiri 1.45). Mockup HTML hanya referensi; jangan pakai WebView. Jangan sentuh file di `/home/aquilaaaaa/.antigem/uploads/`.
- **Immersive fullscreen sticky** di TV (`WindowInsetsControllerCompat`, dipasang lagi di `onWindowFocusChanged`/`onResume`), edge-to-edge (`setDecorFitsSystemWindows(false)`), inset system bar + display cutout diterapkan ke padding root, `clipToPadding=false` dan padding bawah pada grid + panel kanan.
- **R8 aktif** di release kedua modul: `isMinifyEnabled = true`, `isShrinkResources = true`, `isDebuggable = false`, `proguard-android-optimize.txt` + `proguard-rules.pro` (keep komponen manifest & model JSON).
- **Ikon aplikasi TV dimuat async** di `iconExecutor` + cache memori `LruCache` (`AppIconCache`), update item lewat payload agar fokus D-pad tidak terganggu.
- **HP "Terakhir terhubung"**: prefs `recent_sessions` (JSON array `{name,host,port,token}`, maks 8). Jika IP lama gagal, resolve ulang via NSD berdasarkan nama service; 401 → minta PIN.
- **Update checker** ada di kedua modul (paket masing-masing): cek `releases/latest` tanpa token, otomatis maks 1x/hari (`update_prefs`, `last_auto_check`) + tombol manual, pilih aset sesuai packageName, unduh ke `cacheDir/updates`, install via FileProvider `${applicationId}.fileprovider`; Android 8+ minta izin `REQUEST_INSTALL_PACKAGES`; HTTP 404 → `NoReleaseException` → tampil "Belum ada rilis".

## Yang pernah gagal / pelajaran

- Run awal gagal karena variabel env `KEY_PASSWORD`/`KEY_ALIAS` membayangi properti `signingConfig` → di-rename jadi `envKs*`/`envKey*`.
- Compile error yang pernah muncul:
  - `RunningServiceInfo` hanya punya field `ComponentName service` (bukan nama string) → perbaiki ekstraksi package.
  - Smart cast `Runnable` gagal untuk variabel lokal `timeout` yang ditangkap closure → jadikan `val`/nullable eksplisit.
  - `ScrollView.LayoutParams` tidak ada → gunakan `FrameLayout.LayoutParams`/`LinearLayout.LayoutParams`.
  - Duplicate `companion object` di `RemoteService.kt`; `addView(...).also{}` mengembalikan `Unit`; import duplikat.
- Run `8a0b0dd` gagal (dua error di atas), run `19b4584` sukses.
- **Belum pernah diuji di perangkat TV/HP nyata** — hanya lolos compile + build release sign di Actions. Termasuk: fullscreen/inset/notch, perilaku fokus D-pad, overlay & tombol Back, NSD di jaringan nyata, update checker (belum ada release), dan keep rule R8 saat runtime (risiko crash jika ada akses refleksi/JSON yang tersingkat).
- Keystore dan secret sudah dicek di seluruh riwayat git (190+ objek): bersih, hanya nama secret/env. Tidak ada file `.jks/.keystore/.p12` yang di-track.

## Status saat ini

- Branch aktif: `feat/tv-mockup-ui` (sinkron dengan `origin/feat/tv-mockup-ui`), commit terakhir `1c16db1`.
- `main` masih di `da416b9` (UI lama), **belum di-merge** dengan branch fitur.
- Build Actions terakhir untuk `1c16db1`: run `52057197958` **success**.
- Versi: `versionName 1.0.0`, `versionCode 1` di kedua modul. **Belum ada tag `v*` dan belum ada GitHub Release.**
- Ukuran APK release (sebelum → sesudah R8): TV 2.541.961 → 761.392 byte; Phone 2.531.817 → 658.381 byte.
- Fitur dan perbaikan terakhir sudah di-commit & di-push: immersive fullscreen + insets/notch, R8 + shrink, ikon async + cache, 404 update → "Belum ada rilis", README v1.0.0, workflow tag/release.
- Daftar permission final TV: INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE, FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, QUERY_ALL_PACKAGES, REQUEST_INSTALL_PACKAGES, PACKAGE_USAGE_STATS. Phone: INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE, REQUEST_INSTALL_PACKAGES.

## Next step

1. **Menunggu persetujuan user** untuk membuat tag `v1.0.0` (karena belum ada tag/release, tetap v1.0.0/versionCode 1; jika `v1.0.0` sudah ada pakai `v1.0.1`/versionCode 2). Setelah disetujui: `git tag v1.0.0 && git push origin v1.0.0`, pantau Actions sampai sukses, verifikasi release berisi `remot-tv.apk` + `remot-phone.apk`.
2. Uji di perangkat nyata (TV + HP): fullscreen/inset, fokus D-pad, force stop + overlay/batal, NSD/IP manual, update checker (termasuk 404 & install FileProvider), dan build R8 release (tambal keep rule bila crash).
3. Putuskan apakah `feat/tv-mockup-ui` akan di-merge ke `main` (belum di-merge; user belum menyetujui merge).
4. Perbaiki duplikat baris "Immersive fullscreen sticky..." di README.md (baris 27–28) saat menyentuh docs.

## Aturan kerja multi-agent

Pembagian area:

| Area | Pemilik | Cakupan |
|---|---|---|
| Fitur, logic, data | **OpenCode** | Semua logic Kotlin non-UI: `RemoteService.kt`, `ForceStopService.kt`, `TvClient.kt`, `AppRepository.kt` (termasuk `AppIconCache`), `Exclusions.kt`, `UpdateChecker.kt` (kedua modul), `ServerState.kt`, `BootReceiver.kt`, `AppGridAdapter.kt` (logic adapter/data), dan fungsi logic di dalam `MainActivity.kt` (HTTP, discovery, prefs, pairing, update, antrean, force stop, ikon). |
| UI, layout, styling | **Agy** | Tampilan: `res/values/colors.xml`, `themes.xml`, `strings.xml`, `res/drawable/*`, layout/fokus visual, dan fungsi pembangun UI di `MainActivity.kt` TV & phone (`buildUi`, `showScanner`, `showRemote`, `makeButton`, `tvLabel`, `roundedBg`, `statusCard`, style kartu, padding/inset tampilan, teks label UI). Tidak mengubah logic/data di baliknya. |
| File bersama | **Hanya OpenCode** | `settings.gradle.kts`, `build.gradle.kts` root, `tv/build.gradle.kts`, `phone/build.gradle.kts`, `gradle.properties`, `AndroidManifest.xml` (kedua modul), `.github/workflows/build.yml`, `proguard-rules.pro` (kedua modul), `.gitignore`, `README.md`, `AGENTS.md`. Ini mencakup config, dependency, permission, navigasi/komponen manifest, workflow, dan keystore/secret. |

- **Jangan mengedit area agent lain.** Jika sebuah tugas butuh perubahan di area milik agent lain, jangan ubah langsung — tulis kebutuhan secara spesifik di `HANDOFF.md` (file, alasan, perubahan yang diinginkan) lalu lanjutkan bagian sendiri.
- `HANDOFF.md` boleh ditambahkan oleh kedua agent (append-only; jangan hapus catatan agent lain). Sertakan tanggal, dari agent mana, ke agent mana, dan daftar file yang dibutuhkan.
- Karena UI dan logic sama-sama ada di `MainActivity.kt` dan `AppGridAdapter.kt`, edit hanya fungsi milik area sendiri dan jangan refactor fungsi area lain. Bila ragu, tulis di `HANDOFF.md`.
- Build hanya lewat GitHub Actions (jangan Gradle lokal). Jangan commit/push tanpa instruksi user. Jangan pernah commit keystore, password, atau token.
- Jangan mengubah nama file/resource yang dipakai logic tanpa koordinasi lewat `HANDOFF.md` (contoh: `row_bg_checked`, `file_paths`, nama aset `remot-tv.apk`/`remot-phone.apk`).
- Setelah perubahan, pastikan minimal `git diff --check` dan minta/ikuti verifikasi build Actions; catat hasil di `HANDOFF.md` bila relevan.
