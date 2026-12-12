# Third-party notices

This repository does not vendor the reference applications listed in docs/DESIGN.md or docs/COMPARISON_AND_ROADMAP.md (including FocusPodcast, which is licensed under GPL-3.0). Their screenshots, binaries, fonts, strings, and source code are not included; all podcast management, RSS/Atom, OPML, playback enhancement, chapter, and download management features in Castflow are independently implemented from scratch under this repository's MIT License. Do not import GPL or other third-party code without reviewing and preserving the applicable license obligations.

Dependencies are resolved by Gradle: AndroidX/Compose/Media3/Palette, OkHttp, Kotlin and kotlinx.coroutines, Coil and Haze. These projects generally distribute under Apache-2.0; consult the exact resolved artifact POMs and upstream license files for authoritative terms and notices. Gradle wrapper code is from Gradle and distributed under Apache-2.0. MIT for this project's code does not replace dependency licenses. Android system fonts/icons are used through platform/AndroidX APIs; Apple fonts or SF Symbols files are not bundled.

Optional on-device subtitles use `ai.moonshine:moonshine-voice`, distributed under
the MIT License. Moonshine streaming models (eight languages) are not bundled;
users download them on demand from the official Moonshine CDN.

ARM builds replace the AAR's ONNX Runtime with a locally built ONNX Runtime 1.23.2
binary built from Microsoft's MIT-licensed source at commit
`a83fc4d58cb48eb68890dd689f94f28288cf2278`, using Moonshine's published operator
configuration and without KleidiAI/SME optimizations for device compatibility.

Podcasts and catalog artwork belong to publishers. Apple and Xiaomi marks belong to their owners. Only the project's own generated icon concepts/artwork are included under the project license.
