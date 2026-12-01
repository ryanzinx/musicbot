# MusicBot (Paper 1.21.11)

Putar musik dari YouTube atau file lokal di server, lewat Simple Voice Chat.

## Kebutuhan
| Di mana | Apa |
|---|---|
| Server | Paper 1.21.11, Java 21 |
| Server | Plugin **Simple Voice Chat** (modrinth.com/plugin/simple-voice-chat), buka port UDP-nya (bawaan 24454) |
| Server | **yt-dlp** versi terbaru, **ffmpeg**, dan **Deno** (dipakai yt-dlp untuk YouTube; harus ada di PATH) |
| Setiap player | Mod **Simple Voice Chat** (Fabric / NeoForge / Forge) |

Player tanpa mod tidak akan mendengar apa pun. Player Bedrock tidak didukung.

Hosting panel (Pterodactyl dll): program harus bisa dijalankan di dalam container.
Taruh binary-nya di folder server, beri izin eksekusi, lalu isi path lengkap di config.yml.
Sebagian hosting melarang ini; tanyakan dulu ke penyedia.

## Build jadi .jar
- Komputer sendiri (JDK 21 + Maven): jalankan `mvn package`, hasilnya `target/MusicBot-1.0.0.jar`
- Tanpa install apa pun: upload folder proyek ini ke repo GitHub (termasuk folder `.github`),
  buka tab **Actions** > Build plugin > unduh artifact **MusicBot**.

## Pasang
1. Taruh jar MusicBot dan Simple Voice Chat di folder `plugins/`.
2. Nyalakan server, atur `plugins/MusicBot/config.yml`, lalu `music reload`.

## Mode (config.yml)
- `personal` (bawaan): hanya yang memutar yang mendengar
- `nearby`: suara keluar dari posisi player
- `global`: satu antrean untuk semua, kontrol khusus permission `music.dj`

## Perintah
| Perintah | Fungsi |
|---|---|
| `/music play <judul/penyanyi/link>` | Cari dan putar |
| `/music play #3` atau nama persis | Putar lagu dari library |
| `/music play yt:<judul>` | Paksa cari di YouTube |
| `/music skip`, `stop`, `pause`, `resume` | Kontrol |
| `/music queue`, `now`, `remove <n>`, `clear`, `shuffle` | Antrean |
| `/music autoplay on/off`, `loop on/off`, `volume 0-100` | Pengaturan |
| `/music list [halaman]` | Daftar lagu library |

## Console / admin
    music list
    music download https://youtu.be/xxxxxxxxxxx Nama Lagu
    music download https://contoh.com/lagu.mp3 Nama Lagu
    music delete #2
    music for Steve play judul lagu
    music for Steve skip
    music reload

Pada mode global tidak perlu `for`, contoh: `music play judul lagu`.

Upload manual: console tidak bisa menerima file, jadi salin file (mp3, ogg, wav, flac,
m4a, opus, webm, aac) lewat SFTP / file manager ke `plugins/MusicBot/songs/`,
atau pakai `music download <link>`.

## Catatan
- Mengunduh dari YouTube dapat melanggar Ketentuan Layanan YouTube dan hak cipta lagu.
- Jika YouTube gagal: update yt-dlp (`yt-dlp -U`). IP hosting kadang diblokir YouTube
  ("confirm you're not a bot"); cookies bisa diisi lewat `yt-dlp-extra-args`.
