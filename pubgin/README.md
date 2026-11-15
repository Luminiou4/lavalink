# Custom Lavalink v4 Plugins (`pubgin`)

Zero-dependency (JDK 17 stdlib only) custom Lavalink v4 audio source plugins built for this setup.

## Included Plugins (9 Plugins)

| Folder | Package | Features | Search Prefixes |
|---|---|---|---|
| `tiktok/` | `dev.lavalink.tiktok` | TikTok & **Douyin** audio/video extraction (`_ROUTER_DATA` + TikWM + oEmbed), mirror-free CDN playback | `tiktoksearch:`, `douyinsearch:`, `dysearch:` + `tiktok.com` / `douyin.com` / `iesdouyin.com` URLs |
| `tidal/` | `dev.lavalink.tidal` | Tidal OpenAPI OAuth search, track/album/playlist/artist/mix/recommendations, ISRC & mirror fallback | `tdsearch:`, `tdrec:` + `tidal.com` URLs |
| `zingmp3/` | `dev.lavalink.zingmp3` | Zing MP3 v2 signed API, direct `320`/`128` MP3 stream, `#zingchart`, search/track/album/playlist/artist + mirror fallback | `zmp3search:`, `zmsearch:`, `zmp3track:`, `zmp3album:`, `zmp3playlist:`, `zmp3artist:`, `zmp3chart` + `zingmp3.vn` / `mp3.zing.vn` URLs |
| `nhaccuatui/` | `dev.lavalink.nhaccuatui` | NhacCuaTui Nuxt SSR parser, direct `lossless` FLAC / `320` / `128` MP3 streams, search/song/playlist/album/artist + mirror fallback | `nctsearch:`, `ncttrack:`, `nctalbum:`, `nctplaylist:`, `nctartist:` + `nhaccuatui.com` URLs |
| `ncs/` | `dev.lavalink.ncs` | NoCopyrightSounds catalog/search/artist/single track S3 MP3 direct streaming + YouTube mirror fallback | `ncssearch:`, `ncsartist:`, `ncsmusic` + `ncs.io` URLs |
| `instagram/` | `dev.lavalink.instagram` | Instagram Reels / Posts / TV audio DASH + progressive MP4 direct streaming, ISO duration, author, artwork | `igsearch:` + `instagram.com` / `instagr.am` URLs |
| `facebook/` | `dev.lavalink.facebook` | Facebook Watch / Reels / Share links, native HD/SD MP4 streaming, duration (`ms`), creator name, thumbnail | `fbsearch:` + `facebook.com` / `fb.watch` / `fb.com` URLs |
| `threads/` | `dev.lavalink.threads` | Threads voice notes (`audio_src`) & video posts (`video_versions` / DASH), duration, caption, author, artwork | `thsearch:`, `threadssearch:` + `threads.net` / `threads.com` URLs |
| `x/` | `dev.lavalink.x` | X / Twitter video/audio posts via FxTwitter + Syndication fallback, exact duration, author, thumbnail | `xsearch:`, `twsearch:` + `x.com` / `twitter.com` / `fxtwitter.com` / `vxtwitter.com` URLs |

## Directories

- `stubs/`: Minimal compile-only interfaces/annotations matching Lavalink v4, Lavaplayer, Spring Boot, and SLF4J at runtime (never packaged into the output JARs).
- `smoke/`: Live standalone verification harnesses (`SmokeTikTok.java`, `SmokeTidal.java`, `SmokeAll.java`, `SmokeSocial.java`).
- `build.ps1`: Compiles `stubs/` and packages all 9 plugins into `dist/*.jar` with JDK 17 (`--release 17`).

## Build

```powershell
powershell -ExecutionPolicy Bypass -File .\pubgin\build.ps1
```
