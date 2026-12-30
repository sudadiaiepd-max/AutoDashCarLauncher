# DADI DASHBOARD — Car Dashboard & Navigasi GPS Mandiri (Android 8+ / Bebas GMS)

**DADI DASHBOARD** adalah aplikasi **Car Dashboard & Home Launcher mandiri** bergaya Android Auto (*widescreen landscape*) yang dirancang khusus untuk dipasang di tablet Android maupun **tablet Huawei (EMUI / HarmonyOS)** **tanpa ketergantungan Google Play Services (GMS)**.

## Fitur Utama

1. **Peta & Navigasi GPS OpenStreetMap (100% Bebas GMS)**
   - Rendering peta menggunakan **osmdroid** dengan cache lokal hingga 250 MB agar tetap ringan saat koneksi tethering mobil tidak stabil.
   - Mode **Peta Gelap (Malam)** dan **Peta Terang (Siang)** untuk kenyamanan berkendara.
   - Mode **Heading-Up** (peta otomatis berputar mengikuti arah mobil) atau **North-Up**.
   - Menggunakan **Android `LocationManager` bawaan** (GPS & Network), tanpa Google Fused Location / GMS.
   - **Turn-by-Turn Navigation** menggunakan **OSRM** lengkap dengan banner petunjuk belokan, estimasi waktu tiba (ETA), sisa jarak, **panduan suara Bahasa Indonesia** (Android Text-to-Speech), serta **rerouting otomatis** bila keluar jalur.
   - **Pencarian Tujuan & POI Terdekat (Nominatim OSM)**: Cari alamat atau tap cepat kategori **SPBU, Masjid, Bengkel, Restoran, Rumah Sakit, Parkir**, plus simpan posisi **Rumah & Kantor** dan **tekan lama titik mana saja di peta** untuk langsung navigasi.
   - **Mode Simulasi Rute**: Uji coba navigasi turn-by-turn dan panduan suara langsung di dalam ruangan sebelum dipasang di mobil.

2. **Home Launcher Utama Mobil (Landscape Layar Penuh)**
   - Mendukung `CATEGORY_HOME` sehingga dapat ditetapkan sebagai **Aplikasi Beranda (Home Launcher) default** di tablet Huawei — otomatis tampil layar penuh (`sensorLandscape`, *sticky immersive*) setiap tablet menyala.
   - **App Drawer** menampilkan aplikasi yang terpasang di tablet; tekan lama aplikasi untuk menyematkannya ke shortcut Dashboard.
   - **Layar Selalu Menyala** (*Keep Screen On*) selama berkendara (bisa diatur di menu Pengaturan).
   - **Speedometer GPS, Arah Kompas, Trip Meter, Jam Digital & Status Baterai**.

## Cara Memasang di Tablet Huawei

1. **Unduh langsung APK dari tablet Huawei Anda:**
   - [Download DADI-DASHBOARD-v1.0.1-debug.apk](https://github.com/sudadiaiepd-max/AutoDashCarLauncher/raw/main/apk/DADI-DASHBOARD-v1.0.1-debug.apk) (6,8 MB, siap pasang — tersedia juga di tab **Actions → Build DADI DASHBOARD APK**).
2. Di tablet Huawei, buka file `.apk` yang terunduh dan izinkan pemasangan dari sumber tidak dikenal (*Install unknown apps*).
3. Buka **DADI DASHBOARD**, lalu berikan **Izin Lokasi (GPS)** saat diminta.
4. Untuk menjadikannya tampilan utama otomatis saat tablet menyala:
   - Buka tab **Pengaturan** di dock kiri DADI DASHBOARD.
   - Tap **"Jadikan Home Launcher Default"**, lalu pilih **DADI DASHBOARD** pada daftar aplikasi Beranda (*Default Home App* di EMUI / HarmonyOS).

## Build Ulang dari Source Code

```bash
./gradlew assembleDebug
```

File APK akan dihasilkan di `app/build/outputs/apk/debug/app-debug.apk`.
