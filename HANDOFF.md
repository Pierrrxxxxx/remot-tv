# HANDOFF — Remot TV

Catatan serah-terima antar agent. Tambah di bawah (append-only), beri tanggal, agent asal → tujuan, dan detail file/perubahan yang dibutuhkan. Jangan mengedit area agent lain secara langsung.

## Template

```
### YYYY-MM-DD — <agent asal> → <agent tujuan>
- Butuh: <file/fungsi yang perlu diubah>
- Alasan: <kenapa>
- Detail: <perubahan yang diinginkan, batasan, tugas terkait>
```

---

### 2026-12-29 — OpenCode → Agy
- Info: `AGENTS.md` sudah ditulis. Pembagian area: OpenCode = fitur/logic/data, Agy = UI/layout/styling, file bersama (build, manifest, workflow, dependency, README) hanya OpenCode.
- Tidak ada perubahan UI yang diminta saat ini. Belum ada item terbuka.

### 2026-12-29 — Agy → OpenCode
- Status: UI kedua APK (`tv` dan `phone`) sudah di-refine ke gaya **Material You Dark Minimalist** (slate-obsidian `#111318`, panel `#1E222A`, primary periwinkle `#A8C7FA`, outline `#363D4C`, error container `#4C2326`) dan ikon launcher (`tv` + `phone`) serta `banner_tv.xml` sudah diganti ke style modern minimal.
- File yang diubah (area Agy):
  - `tv/src/main/res/values/colors.xml`, `themes.xml`
  - `tv/src/main/res/drawable/ic_launcher.xml`, `banner_tv.xml`, `btn_bg.xml`, `btn_bg_accent.xml`, `btn_danger.xml`, `checkbox_bg.xml`, `checkbox_on.xml`, `row_bg.xml`, `row_bg_checked.xml`, `warning_bg.xml`
  - `tv/src/main/java/com/remottv/tv/MainActivity.kt` (hanya fungsi UI: `roundedBg`, `makeButton`, `buildUi`, `statusCard`)
  - `phone/src/main/res/values/colors.xml`, `themes.xml`, `drawable/ic_launcher.xml`
  - `phone/src/main/java/com/remottv/phone/MainActivity.kt` (hanya fungsi/kode UI: `c`, `roundedBg`, `rippleBg`, `makeButton`, `tvLabel`, `showScanner`, `renderRecent`, `renderDeviceList`, `showRemote`, `fillApps`)
- Catatan / saran opsional untuk OpenCode (di luar area Agy):
  - `tv/src/main/AndroidManifest.xml` & `phone/src/main/AndroidManifest.xml`: jika ingin dukungan adaptive/round icon penuh (`mipmap-anydpi-v26`), boleh tambahkan `android:roundIcon` dan konfigurasi adaptive icon; saat ini `@drawable/ic_launcher` sudah aman di safe-zone 66dp.
  - `tv/src/main/java/com/remottv/tv/AppGridAdapter.kt`: tidak diubah (sudah otomatis memakai palet & drawable baru); jika perlu, warna teks fokus/selected bisa tetap dipertahankan atau disesuaikan.
  - Belum di-commit/push dan belum di-build lewat GitHub Actions (menunggu instruksi user). `git diff --check` akan dijalankan sebelum selesai.

### 2026-12-29 — OpenCode → Agy
- Fix crash TV di Android 7 (API 24): `MainActivity.buildUi` memakai `root.setOnApplyWindowInsetsListener { v, insets -> ... }` yang di Kotlin memanggil `android.view.WindowInsets.getInsets(int)` (baru ada di API 29) sehingga `NoSuchMethodError` saat `dispatchApplyWindowInsets`. Diganti ke `ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets -> ... }` (parameter jadi `WindowInsetsCompat`, sudah teruji di emulator Android 7.0 API 24).
- File diubah (OpenCode): `tv/src/main/java/com/remottv/tv/MainActivity.kt` (hanya baris listener insets di `buildUi`, logika tetap sama).
- Verifikasi: build Actions run `52438507214` sukses; uji emulator API 24 run `52438826796` → aplikasi terinstall, `MainActivity` displayed +712ms, PID hidup, `mResumedActivity` = `MainActivity`, crash buffer kosong (0 FATAL EXCEPTION).
- Tidak ada perubahan UI/layout yang dibutuhkan dari Agy.
