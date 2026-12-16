# CheatWatch (Fabric 1.21.11, client-side, no Fabric API needed)

Spots blatant PvP cheaters just from fighting them. Everything stays on your client:
nothing is sent to the server, nothing is saved, no popups, no sounds.

## Use
- `/cheats <player>` - result shown only to you (works with partial names)
- `/cheats` - opens the settings menu

Fight data lives in memory only and is wiped every time you join a server.

## Tags
`MAYBE CHEATING` -> `HIGHLY LIKELY CHEATING` -> `CHEATING` (only for blatant, repeated evidence).
The report also shows counts (reach hits, ~3-block hits, aim locks, swings landed).

## Get the jar from GitHub (no setup on your PC)
1. Make a new repo on github.com and upload everything in this folder
   (Add file -> Upload files; keep the `.github` folder - if your browser hides it, drag the whole folder in).
2. Open the repo's **Actions** tab -> the `build` run -> scroll to **Artifacts** -> download `cheatwatch-jar`.
3. Unzip it, put `cheatwatch-1.0.0.jar` in your Minecraft `mods` folder.

For a public download page: push a tag like `v1.0.0` and the jar is attached to a GitHub Release.

## Build locally
JDK 21 + Gradle 9.2.1: `gradle build` -> `build/libs/cheatwatch-1.0.0.jar` (not the `-sources` one).
