import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.ByteArrayInputStream
import java.io.File
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Extracts only the `androidx.compose.material.icons.*` `.class` files actually
 * referenced by `library/ui/icons.tsv` and `library/ui/src/main` out of the
 * ~84 MB / 11,105-class `material-icons-extended` artifact into a ~1 MB JAR.
 *
 * Every app module depends on `:library:ui`, so shipping the full 84 MB JAR on
 * the runtime classpath forced every app's `minifyReleaseWithR8` task to parse
 * and tree-shake ~10,800 unused icon classes (6.4 GB of redundant R8 input
 * across 76 apps). Copying the exact upstream `.class` bytes with sorted names
 * and zeroed timestamps keeps every APK byte-for-byte identical and deterministic.
 */
@CacheableTask
abstract class ExtractUsedMaterialIconsTask : DefaultTask() {

    @get:Classpath
    abstract val sourceArchives: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val kotlinSources: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputJar: RegularFileProperty

    @TaskAction
    fun extract() {
        val wantedPrefixes = LinkedHashSet<String>()
        collectFromManifest(manifest.get().asFile, wantedPrefixes)
        for (ktFile in kotlinSources.files) {
            if (ktFile.isFile && ktFile.extension == "kt") {
                collectFromKotlinSource(ktFile, wantedPrefixes)
            }
        }

        val entries = TreeMap<String, ByteArray>()
        for (archive in sourceArchives.files.sortedBy { it.name }) {
            if (!archive.isFile || !archive.name.contains("material-icons-extended")) continue
            when (archive.extension.lowercase()) {
                "aar" -> extractFromAar(archive, wantedPrefixes, entries)
                "jar" -> extractFromJar(archive, wantedPrefixes, entries)
            }
        }

        val outFile = outputJar.get().asFile
        outFile.parentFile.mkdirs()
        ZipOutputStream(outFile.outputStream().buffered()).use { zos ->
            for ((name, bytes) in entries) {
                val entry = ZipEntry(name).apply { time = 0L }
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }

    private fun collectFromManifest(file: File, out: MutableSet<String>) {
        file.forEachLine { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachLine
            val cols = raw.split('\t')
            if (cols.size < 3) return@forEachLine
            val src = cols[2].trim()
            if (src.startsWith("drawable:") || src.startsWith("vector:")) return@forEachLine
            val parts = src.split('.')
            if (parts.size < 2) return@forEachLine
            val iconName = parts.last()
            val pkgPath = parts.dropLast(1).joinToString("/") { it.lowercase() }
            addIconPrefix(pkgPath, iconName, out)
        }
    }

    private fun collectFromKotlinSource(file: File, out: MutableSet<String>) {
        val text = file.readText()
        for (match in MATERIAL_ICON_REF_REGEX.findAll(text)) {
            val pkgPath = match.groupValues[1].replace('.', '/')
            val iconName = match.groupValues[2]
            addIconPrefix(pkgPath, iconName, out)
        }
    }

    private fun addIconPrefix(pkgPath: String, iconName: String, out: MutableSet<String>) {
        val base = "androidx/compose/material/icons/$pkgPath/$iconName"
        out += "${base}Kt"
        if (iconName.firstOrNull()?.isDigit() == true) {
            out += "androidx/compose/material/icons/$pkgPath/_${iconName}Kt"
        }
    }

    private fun shouldKeep(name: String, wantedPrefixes: Set<String>): Boolean {
        if (name.endsWith(".kotlin_module") || name.endsWith(".version")) return true
        if (!name.endsWith(".class")) return false
        val withoutExt = name.removeSuffix(".class")
        val topLevel = withoutExt.substringBefore('$')
        return topLevel in wantedPrefixes
    }

    private fun extractFromAar(
        aar: File,
        wantedPrefixes: Set<String>,
        out: MutableMap<String, ByteArray>,
    ) {
        ZipFile(aar).use { zip ->
            val classesEntry = zip.getEntry("classes.jar") ?: return
            val classesBytes = zip.getInputStream(classesEntry).readBytes()
            ZipInputStream(ByteArrayInputStream(classesBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory && shouldKeep(entry.name, wantedPrefixes)) {
                        out[entry.name] = zis.readBytes()
                    }
                    zis.closeEntry()
                }
            }
        }
    }

    private fun extractFromJar(
        jar: File,
        wantedPrefixes: Set<String>,
        out: MutableMap<String, ByteArray>,
    ) {
        ZipFile(jar).use { zip ->
            val enum = zip.entries()
            while (enum.hasMoreElements()) {
                val entry = enum.nextElement()
                if (!entry.isDirectory && shouldKeep(entry.name, wantedPrefixes)) {
                    out[entry.name] = zip.getInputStream(entry).readBytes()
                }
            }
        }
    }

    private companion object {
        val MATERIAL_ICON_REF_REGEX = Regex(
            """androidx\.compose\.material\.icons\.((?:automirrored\.)?(?:filled|outlined|rounded|sharp|twotone))\.([A-Za-z0-9_]+)"""
        )
    }
}
