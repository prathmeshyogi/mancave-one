# Mancave One

A private, offline Android app that keeps one person's things in one calm place: notes, wants, needs, people, clothes, films, music, finance, collectibles, documents, wellbeing, places to explore, and a vault.

No accounts, no tracking and no server. Everything a person saves stays on their own phone.

## Get the app

1. On an Android phone (Android 12 or newer), open the [newest version](https://github.com/prathmeshyogi/mancave-one/releases/latest) and download `MancaveOne.apk`.
2. Open it and tap Install. Android may ask once whether your browser may install apps.

After that the app finds new versions by itself: Settings, App. It never installs anything without a tap, and what you saved stays.

## When it uses the internet

- At most once a day it reads one small file here to see whether there is a newer version. Nothing about you is sent; GitHub sees an internet address, as any website does.
- When you add or share a link, it asks that site for its title and picture. Spotify covers come from Spotify.
- Removing a photo's background happens on the phone, with Google's ML Kit; the app sends the photo nowhere. Google Play services may download that tool once, and works under Google's own terms. The part of ML Kit that would send usage statistics from this app is left out.

**All content in this repository is made up.** It holds no personal data, no backups and no signing key.

## What is here

| Path | What it is |
|---|---|
| `draft.src.html` | The app: home, search and most pages |
| `notes.src.html`, `people.src.html`, `wear.src.html` | Three pages that are joined into the app |
| `find.js` | The search |
| `build.ps1`, `join-rooms.ps1` | Put the pages, fonts and libraries together |
| `serve.ps1`, `screen.html` | Preview on a PC at real phone size |
| `android-app` | The phone side: saving, vault, backup, reminders, sharing, updates |
| `tests`, `tools` | Automatic checks |

## See it on a PC (Windows)

```powershell
.\build.ps1 wear; .\build.ps1 people; .\build.ps1 notes; .\build.ps1 draft
.\serve.ps1
```

Then open http://localhost:8765

## Build the Android app

`android-app\build-apk.ps1` expects two things that are not in this repository:

1. A folder `android-tools` next to this one, holding a `jdk`, the Android `build-tools` and an Android `platform`.
2. Your own signing key in `android-app\signing`: `mancave.jks`, and its password in `key.txt`. Never upload these.

`build-apk.ps1 -Test` builds a separate test app with its own data.

Removing backgrounds needs Google's ML Kit subject segmentation and the libraries it depends on, unpacked in `android-tools\cutout`. They are not in this repository. Without them the app is built without that button.

## Checks

```powershell
.\tools\gate.ps1
```

## Made by others

GSAP, ScrollTrigger and Lenis, and the fonts Michroma, Outfit, Anybody and Roboto, belong to their makers and keep their own licences: see `lib\font-licences.txt` and `lib\library-licences.txt`. The finished app also holds Google's ML Kit and Google Play services libraries, under Google's terms, and AndroidX and Firebase parts, under the Apache License 2.0.
