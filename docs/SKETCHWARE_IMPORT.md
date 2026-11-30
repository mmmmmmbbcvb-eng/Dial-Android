# Sketchware Pro import

The source archive used for this repository is `Dial_v19_lyrics_share.swb`.

The SWB container stores the Java and resource files inside the Sketchware project structure. When converting to a standard Android Gradle project, preserve the package `com.my.dial`, resource IDs and local libraries rather than rewriting the implementation.

Important source entry points:
- `DialActivity.java`
- `HomeDial.java`
- `PlayerUi.java`
- `PlayerHub.java`
- `SearchPage.java`
- `PlaylistsPage.java`
- `DetailPage.java`
- `LyricsShare.java`
- `YtMusic.java`
- `InnerTube.java`
