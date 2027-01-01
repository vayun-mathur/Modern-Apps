import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// DSL for declaring which Material Symbol an app's launcher icon is built from:
//
//     launcherIcon {
//         symbol = "calendar_month"
//     }
//
// `common-conventions-app` reads this and generates the app's adaptive-icon
// foreground vector at build time, so no ic_launcher_foreground.xml is committed.
interface LauncherIconExtension {
    /** Material Symbols name, e.g. "calendar_month" (the `materialsymbolsoutlined` style). */
    val symbol: Property<String>

    /**
     * Fraction of the 960 viewport the symbol occupies within the adaptive-icon
     * safe zone. Defaults to 0.58; lower values render a smaller glyph with more
     * padding. The translate is derived so the glyph stays centered.
     */
    val scale: Property<Double>
}

// Downloads the outlined Material Symbol at [ref], wraps its path in the standard
// adaptive-icon foreground vector, and writes it into an AGP-managed generated res
// directory. Raw symbol XML is cached under [cacheDir] so `clean` builds and
// offline rebuilds don't re-hit the network.
abstract class GenerateLauncherIconTask : DefaultTask() {
    @get:Input
    @get:Optional
    abstract val symbol: Property<String>

    @get:Input
    abstract val ref: Property<String>

    @get:Input
    abstract val scale: Property<Double>

    /**
     * True only for app modules (set by `common-conventions-app`): also emit the
     * per-app `Theme.General` splash override (see [SPLASH_THEME]). Wear modules
     * leave this unset — they do not depend on `:library`, so the parent style
     * would not resolve there.
     */
    @get:Input
    @get:Optional
    abstract val splashTheme: Property<Boolean>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val sym = symbol.orNull?.takeIf { it.isNotBlank() }
            ?: throw GradleException(
                "No launcher icon symbol set for ${path.substringBeforeLast(':')}. " +
                    "Declare one in build.gradle.kts:\n\n    launcherIcon {\n        symbol = \"calendar_month\"\n    }\n"
            )
        val gitRef = ref.get()
        val raw = fetchRawSymbol(sym, gitRef)
        val pathData = PATH_DATA.find(raw)?.groupValues?.get(1)
            ?: throw GradleException("Could not find android:pathData in Material Symbol '$sym' (ref $gitRef)")

        // Wipe outputDir first so flipping splashTheme off cannot leave stale
        // values/generated_splash_theme.xml behind across incremental runs.
        val outRoot = outputDir.get().asFile
        outRoot.deleteRecursively()

        val drawableDir = outRoot.resolve("drawable").apply { mkdirs() }
        drawableDir.resolve("ic_launcher_foreground.xml").writeText(wrap(pathData, LIGHT_TINT))

        // Emit the adaptive-icon wrapper too, so no ic_launcher.xml is committed per app.
        // It references the generated foreground, the standard monochrome layer, and the
        // per-app @color/ic_launcher_background (still declared in each app's values).
        val mipmapDir = outRoot.resolve("mipmap-anydpi-v26").apply { mkdirs() }
        mipmapDir.resolve("ic_launcher.xml").writeText(ADAPTIVE_ICON)
        mipmapDir.resolve("ic_launcher_round.xml").writeText(ADAPTIVE_ICON)

        // Per-app splash theme + transparent splash logo: :library's
        // Theme.General.Base cannot name an app's icon (a library link has no
        // app icon), so the app module — where the generated icon above does
        // resolve — defines Theme.General itself as Base plus its own splash
        // icon. Pointing windowSplashScreenAnimatedIcon at a dedicated
        // transparent foreground vector (@drawable/ic_splash_logo) instead of
        // @mipmap/ic_launcher avoids the opaque adaptive-icon background box
        // on OEM/square-mask launchers while keeping ic_launcher_foreground
        // pinned to black over @color/ic_launcher_background (#FFFFFF). Day
        // and night drawables provide high-contrast black-on-light and
        // white-on-dark glyphs over Theme.General.Base's ?android:attr/colorBackground
        // without relying on theme-attribute resolution inside SystemUI's
        // starting-window drawer.
        if (splashTheme.orNull == true) {
            drawableDir.resolve("ic_splash_logo.xml").writeText(wrap(pathData, LIGHT_TINT))
            val drawableNightDir = outRoot.resolve("drawable-night").apply { mkdirs() }
            drawableNightDir.resolve("ic_splash_logo.xml").writeText(wrap(pathData, DARK_TINT))
            val valuesDir = outRoot.resolve("values").apply { mkdirs() }
            valuesDir.resolve("generated_splash_theme.xml").writeText(SPLASH_THEME)
        }
    }

    private fun fetchRawSymbol(sym: String, gitRef: String): String {
        val cached = cacheDir.get().asFile.resolve(gitRef).resolve("${sym}_24px.xml")
        if (cached.isFile && cached.length() > 0) return cached.readText()

        val url =
            "https://raw.githubusercontent.com/google/material-design-icons/$gitRef" +
                "/symbols/android/$sym/materialsymbolsoutlined/${sym}_24px.xml"
        val text = try {
            val conn = URI(url).toURL().openConnection().apply {
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            conn.getInputStream().bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            throw GradleException(
                "Failed to download Material Symbol '$sym' from $url. " +
                    "Check the symbol name and network access.",
                e,
            )
        }
        if (!PATH_DATA.containsMatchIn(text)) {
            throw GradleException("Material Symbol '$sym' not found at ref $gitRef (url: $url)")
        }
        // Atomic write via temp file in the same directory so concurrent app
        // tasks sharing material-symbols-cache never read a half-written XML.
        val parent = cached.parentFile.apply { mkdirs() }.toPath()
        val tmp = Files.createTempFile(parent, "${sym}_", ".tmp")
        try {
            Files.writeString(tmp, text)
            try {
                Files.move(tmp, cached.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, cached.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            Files.deleteIfExists(tmp)
            throw e
        }
        return text
    }

    private fun wrap(pathData: String, tint: String): String {
        val s = scale.get()
        val translate = (VIEWPORT - VIEWPORT * s) / 2.0
        return """
        |<vector xmlns:android="http://schemas.android.com/apk/res/android"
        |    android:width="108dp"
        |    android:height="108dp"
        |    android:viewportWidth="960"
        |    android:viewportHeight="960"
        |    android:tint="$tint">
        |  <group android:scaleX="${fmt(s)}"
        |      android:scaleY="${fmt(s)}"
        |      android:translateX="${fmt(translate)}"
        |      android:translateY="${fmt(translate)}">
        |    <path
        |        android:fillColor="@android:color/white"
        |        android:pathData="$pathData"/>
        |  </group>
        |</vector>
        |
        """.trimMargin()
    }

    private fun fmt(v: Double): String {
        val s = v.toString()
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }

    private companion object {
        const val VIEWPORT = 960.0
        const val LIGHT_TINT = "#000000"
        const val DARK_TINT = "#FFFFFF"
        val PATH_DATA = Regex("""android:pathData="([^"]*)"""")
        val ADAPTIVE_ICON = """
            |<?xml version="1.0" encoding="utf-8"?>
            |<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
            |    <background android:drawable="@color/ic_launcher_background"/>
            |    <foreground android:drawable="@drawable/ic_launcher_foreground"/>
            |    <monochrome android:drawable="@drawable/ic_launcher_foreground"/>
            |</adaptive-icon>
            |
        """.trimMargin()
        val SPLASH_THEME = """
            |<?xml version="1.0" encoding="utf-8"?>
            |<!-- Generated per app: this app's transparent foreground logo
            |     (black in light mode, white in dark mode) as the Android 12+
            |     splash icon, over the shared splash background from
            |     Theme.General.Base. -->
            |<resources>
            |    <style name="Theme.General" parent="Theme.General.Base">
            |        <item name="android:windowSplashScreenAnimatedIcon">@drawable/ic_splash_logo</item>
            |    </style>
            |</resources>
            |
        """.trimMargin()
    }
}
