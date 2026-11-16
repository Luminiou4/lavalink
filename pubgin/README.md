# Custom Lavalink v4 Plugin (`pubgin`)

Zero-dependency (JDK 17 stdlib only) custom Lavalink v4 audio source plugin built for this setup.

## Included Plugin

| Folder | Package | Features | Search Prefixes |
|---|---|---|---|
| `tiktok/` | `dev.lavalink.tiktok` | TikTok & **Douyin** audio/video extraction (`_ROUTER_DATA` + TikWM + oEmbed), pooled HTTP/2 + streaming retries, mirror-free CDN playback | `tiktoksearch:`, `douyinsearch:`, `dysearch:` + `tiktok.com` / `douyin.com` / `iesdouyin.com` URLs |

## Directories

- `stubs/`: Minimal compile-only interfaces/annotations matching Lavalink v4, Lavaplayer, Spring Boot, Apache HttpClient, and SLF4J at runtime (never packaged into the output JAR).
- `smoke/`: Live standalone verification harness (`SmokeTikTok.java`).
- `build.ps1`: Compiles `stubs/` and packages `tiktok-plugin-1.0.0.jar` into `dist/` with JDK 17 (`--release 17`).

## Build

```powershell
powershell -ExecutionPolicy Bypass -File .\pubgin\build.ps1
```
