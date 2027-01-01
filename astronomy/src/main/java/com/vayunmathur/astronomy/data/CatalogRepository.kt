package com.vayunmathur.astronomy.data

import android.content.Context
import com.vayunmathur.astronomy.data.model.Constellation
import com.vayunmathur.astronomy.data.model.ConstellationArt
import com.vayunmathur.astronomy.data.model.ConstellationArtCatalog
import com.vayunmathur.astronomy.data.model.ConstellationsCatalog
import com.vayunmathur.astronomy.data.model.DeepSkyCatalog
import com.vayunmathur.astronomy.data.model.DeepSkyObject
import com.vayunmathur.astronomy.data.model.OrbitalElements
import com.vayunmathur.astronomy.data.model.OrbitalElementsCatalog
import com.vayunmathur.astronomy.data.model.SatelliteEntry
import com.vayunmathur.astronomy.data.model.SatellitesCatalog
import com.vayunmathur.astronomy.data.model.Star
import com.vayunmathur.astronomy.data.model.StarsCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.vayunmathur.library.log.Log as MaLog

/** Loads bundled catalogs from assets, falling back to built-in data when unreadable. */
class CatalogRepository(
    private val context: Context,
    /** Reads one bundled asset as text, or null when it cannot be read. Injectable for tests. */
    private val assetLoader: (String) -> String? = { path ->
        try {
            context.assets
                .open(path)
                .bufferedReader()
                .use { it.readText() }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            MaLog.error(TAG, "Failed to read bundled asset '$path'", expected)
            null
        }
    },
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    var stars: List<Star> = emptyList()
        private set
    var constellations: List<Constellation> = emptyList()
        private set
    var constellationArt: List<ConstellationArt> = emptyList()
        private set
    var deepSky: List<DeepSkyObject> = emptyList()
        private set
    var planets: List<OrbitalElements> = emptyList()
        private set
    var earth: OrbitalElements? = null
        private set
    var satellites: List<SatelliteEntry> = emptyList()
        private set

    @Volatile private var loaded = false

    suspend fun loadAll() =
        withContext(Dispatchers.IO) {
            if (loaded) return@withContext
            stars = loadStars()
            constellations = loadConstellations()
            constellationArt = loadConstellationArt()
            deepSky = loadDeepSky()
            val orbital = loadOrbital()
            planets = orbital.planets
            earth = planets.firstOrNull { it.id == "EARTH" }
            satellites = loadSatellites()
            loaded = true
        }

    private fun loadJsonAsset(path: String): String? = assetLoader(path)

    private inline fun <T> decodeCatalog(
        path: String,
        fallback: T,
        decodeWrapped: (String) -> T,
        decodeBareList: (String) -> T,
    ): T {
        val text = loadJsonAsset(path) ?: return fallback
        try {
            return decodeWrapped(text)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            MaLog.debug(TAG, "Wrapped catalog decode failed for '$path', trying bare list", expected)
        }
        return try {
            decodeBareList(text)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            MaLog.error(TAG, "Catalog decode failed for '$path'; using built-in fallback", expected)
            fallback
        }
    }

    private fun loadStars(): List<Star> =
        decodeCatalog(
            path = "catalog/stars.json",
            fallback = BuiltInCatalogs.stars,
            decodeWrapped = { json.decodeFromString<StarsCatalog>(it).stars },
            decodeBareList = { json.decodeFromString<List<Star>>(it) },
        )

    private fun loadConstellations(): List<Constellation> =
        decodeCatalog(
            path = "catalog/constellations.json",
            fallback = BuiltInCatalogs.constellations,
            decodeWrapped = { json.decodeFromString<ConstellationsCatalog>(it).constellations },
            decodeBareList = { json.decodeFromString<List<Constellation>>(it) },
        )

    private fun loadConstellationArt(): List<ConstellationArt> =
        decodeCatalog(
            path = "catalog/constellation_art.json",
            fallback = emptyList(),
            decodeWrapped = { json.decodeFromString<ConstellationArtCatalog>(it).art },
            decodeBareList = { json.decodeFromString<List<ConstellationArt>>(it) },
        )

    private fun loadDeepSky(): List<DeepSkyObject> =
        decodeCatalog(
            path = "catalog/messier.json",
            fallback = BuiltInCatalogs.messier,
            decodeWrapped = { json.decodeFromString<DeepSkyCatalog>(it).objects },
            decodeBareList = { json.decodeFromString<List<DeepSkyObject>>(it) },
        )

    private fun loadOrbital(): OrbitalElementsCatalog =
        decodeCatalog(
            path = "catalog/orbital_elements.json",
            fallback = OrbitalElementsCatalog(BuiltInCatalogs.orbital),
            decodeWrapped = { json.decodeFromString<OrbitalElementsCatalog>(it) },
            decodeBareList = { OrbitalElementsCatalog(json.decodeFromString<List<OrbitalElements>>(it)) },
        )

    private fun loadSatellites(): List<SatelliteEntry> =
        decodeCatalog(
            path = "catalog/satellites.json",
            fallback = BuiltInSatellites.satellites,
            decodeWrapped = { json.decodeFromString<SatellitesCatalog>(it).satellites },
            decodeBareList = { json.decodeFromString<List<SatelliteEntry>>(it) },
        )

    private companion object {
        const val TAG = "CatalogRepository"
    }
}

/** Small built-in fallback catalogs used when a bundled asset is missing or unreadable. */
object BuiltInCatalogs {
    val stars: List<Star> =
        listOf(
            // RA/Dec (radians, J2000) match the bundled catalog/stars.json entries
            // of the same names; the fallback is what renders when the asset
            // cannot be read, so it must place the named stars on the real sky.
            Star(
                1,
                1.7677953696021995,
                -0.291751258517685,
                -1.44,
                0.0,
                "Sirius",
                "Sirius",
                "Alpha",
                null,
                "CMa",
                8.6,
                "A1V",
            ),
            Star(
                2,
                1.6753053519997292,
                -0.9197127748902675,
                -0.62,
                0.0,
                "Canopus",
                "Canopus",
                "Alpha",
                null,
                "Car",
                310.0,
                "A9 II",
            ),
            Star(
                3,
                3.7335290285420872,
                0.33479621805862125,
                -0.05,
                0.01,
                "Arcturus",
                "Arcturus",
                "Alpha",
                null,
                "Boo",
                36.7,
                "K0 III",
            ),
            Star(
                4,
                4.873563095509031,
                0.6769031163973025,
                -0.05,
                0.15,
                "Vega",
                "Vega",
                "Alpha",
                null,
                "Lyr",
                25.0,
                "A0 Va",
            ),
            Star(
                5,
                1.381816412648801,
                0.8028163926341112,
                0.03,
                0.15,
                "Capella",
                "Capella",
                "Alpha",
                null,
                "Aur",
                42.9,
                "G3 III",
            ),
            Star(
                6,
                1.3724303693276385,
                -0.143145630755865,
                0.08,
                0.0,
                "Rigel",
                "Rigel",
                "Beta",
                null,
                "Ori",
                860.0,
                "B8 Ia",
            ),
            Star(
                7,
                2.004083041242831,
                0.09119333187796,
                0.12,
                0.0,
                "Procyon",
                "Procyon",
                "Alpha",
                null,
                "CMi",
                11.46,
                "F5 IV-V",
            ),
            Star(
                8,
                1.5497291183713153,
                0.12927763169419373,
                0.42,
                0.0,
                "Betelgeuse",
                "Betelgeuse",
                "Alpha",
                null,
                "Ori",
                642.5,
                "M1-M2 Ia-Iab",
            ),
            Star(
                9,
                0.42635506591376426,
                -0.9989698692415762,
                0.42,
                -0.21,
                "Achernar",
                "Achernar",
                "Alpha",
                null,
                "Eri",
                139.0,
                "B6 Vep",
            ),
            Star(
                10,
                3.681875660376148,
                -1.053708314075195,
                0.50,
                0.14,
                "Hadar",
                "Agena",
                "Beta",
                null,
                "Cen",
                390.0,
                "B1 III",
            ),
            Star(
                11,
                5.195772105546999,
                0.15478141706831,
                0.61,
                0.0,
                "Altair",
                "Altair",
                "Alpha",
                null,
                "Aql",
                16.73,
                "A7 V",
            ),
            Star(
                12,
                1.2039308112027507,
                0.2881416661221312,
                0.76,
                0.07,
                "Aldebaran",
                "Aldebaran",
                "Alpha",
                null,
                "Tau",
                65.0,
                "K5 III",
            ),
            Star(
                13,
                4.317105466000638,
                -0.4613254705959812,
                0.77,
                0.39,
                "Antares",
                "Antares",
                "Alpha",
                21,
                "Sco",
                550.0,
                "M1.5 Iab-b",
            ),
            Star(
                14,
                3.2576512815622607,
                -1.1012869028642311,
                0.79,
                0.14,
                "Acrux",
                "Acrux",
                "Alpha",
                null,
                "Cru",
                321.0,
                "B0.5 IV",
            ),
            Star(
                15,
                3.5133172180991257,
                -0.194801818024575,
                0.87,
                -0.04,
                "Spica",
                "Spica",
                "Alpha",
                67,
                "Vir",
                250.0,
                "B1 III-IV",
            ),
            Star(
                16,
                2.0303268874812184,
                0.4891494417459975,
                0.97,
                0.0,
                "Pollux",
                "Pollux",
                "Beta",
                78,
                "Gem",
                33.78,
                "K0 III",
            ),
            Star(
                17,
                6.011133383906492,
                -0.5170055514089774,
                1.06,
                1.48,
                "Fomalhaut",
                "Fomalhaut",
                "Alpha",
                null,
                "PsA",
                25.13,
                "A4 V",
            ),
            Star(
                18,
                3.349817026601454,
                -1.0417654498397388,
                1.14,
                1.42,
                "Mimosa",
                "Becrux",
                "Beta",
                null,
                "Cru",
                280.0,
                "B0.5 III",
            ),
            Star(
                19,
                5.416768542177067,
                0.790290982752855,
                1.16,
                0.09,
                "Deneb",
                "Deneb",
                "Alpha",
                50,
                "Cyg",
                2600.0,
                "A2 Ia",
            ),
            Star(
                20,
                0.6622870748653336,
                1.5579526129751475,
                1.98,
                0.0,
                "Polaris",
                "Polaris",
                "Alpha",
                1,
                "UMi",
                433.0,
                "F7 Ib",
            ),
            Star(
                21,
                2.896065350203451,
                1.0777588446528075,
                2.9,
                0.0,
                "Dubhe",
                "Dubhe",
                "Alpha",
                50,
                "UMa",
                123.0,
                "F7",
            ),
            Star(
                22,
                0.17674488133148336,
                0.9867625763100912,
                2.7,
                0.0,
                "Schedar",
                "Schedar",
                "Alpha",
                18,
                "Cas",
                228.0,
                "K0 IIIa",
            ),
            Star(
                23,
                0.040025852830323276,
                1.0323584043676326,
                2.2,
                0.0,
                "Caph",
                "Caph",
                "Beta",
                8,
                "Cas",
                54.0,
                "F2 III-IV",
            ),
            Star(
                24,
                4.953529829382003,
                -0.4589643844760175,
                2.1,
                0.0,
                "Nunki",
                "Nunki",
                "Sigma",
                0,
                "Sgr",
                228.0,
                "B2.5 V",
            ),
            Star(
                25,
                3.838179211777228,
                -1.0617531757704175,
                0.4,
                0.0,
                "Rigil Kentaurus",
                "Rigil Kentaurus",
                "Alpha",
                null,
                "Cen",
                4.37,
                "G2 V",
            ),
            Star(
                26,
                1.983558270234413,
                0.5565554130270287,
                0.77,
                0.0,
                "Castor",
                "Castor",
                "Alpha",
                66,
                "Gem",
                52.0,
                "A1 V",
            ),
            Star(
                27,
                3.349817026601454,
                -1.0417654498397388,
                1.25,
                0.0,
                "Beta Crucis",
                "Mimosa",
                "Beta",
                null,
                "Cru",
                280.0,
                "B0.5 III",
            ),
        ) + generateFillerStars()

    private const val FILLER_STAR_COUNT = 4000

    private fun generateFillerStars(): List<Star> {
        val rnd = java.util.Random(42)
        val list = mutableListOf<Star>()
        var id = 100
        for (i in 0 until FILLER_STAR_COUNT) {
            val ra = rnd.nextDouble() * 2 * Math.PI
            val sinDec = rnd.nextDouble() * 2 - 1
            val dec = kotlin.math.asin(sinDec)
            val mag = 3.5 + rnd.nextDouble() * 3.0
            val bv = rnd.nextDouble() * 2 - 0.5
            list.add(Star(id++, ra, dec, mag, bv, null, null, null, null, null, null, null))
        }
        return list
    }

    val constellations: List<Constellation> =
        listOf(
            Constellation("UMa", "Ursa Major", listOf(listOf(21, 22), listOf(22, 23))),
            Constellation("UMi", "Ursa Minor", listOf(listOf(20, 21))),
            Constellation("Ori", "Orion", listOf(listOf(8, 6), listOf(6, 1))),
            Constellation("Cas", "Cassiopeia", listOf(listOf(22, 23))),
            Constellation("Sco", "Scorpius", listOf(listOf(13, 24))),
            Constellation("Cru", "Crux", listOf(listOf(14, 27))),
            Constellation("Lyr", "Lyra", listOf(listOf(4, 19))),
            Constellation("Gem", "Gemini", listOf(listOf(16, 26))),
            Constellation("Cen", "Centaurus", listOf(listOf(25, 14))),
        )

    // RA/Dec (radians, J2000) match the bundled catalog/messier.json entries.
    val messier: List<DeepSkyObject> =
        listOf(
            DeepSkyObject(
                "M31",
                "Andromeda Galaxy",
                0.1864011641129944,
                0.7202746930177839,
                3.4,
                "galaxy",
                178.0,
                "And",
            ),
            DeepSkyObject("M42", "Orion Nebula", 1.462971630935939, -0.09409244530426629, 4.0, "nebula", 65.0, "Ori"),
            DeepSkyObject("M45", "Pleiades", 0.990474350506782, 0.4209158197157165, 1.6, "cluster", 110.0, "Tau"),
            DeepSkyObject("M13", "Hercules Cluster", 4.3706535128442, 0.6363470452771326, 5.8, "cluster", 20.0, "Her"),
            DeepSkyObject(
                "M51",
                "Whirlpool Galaxy",
                3.5337786084884306,
                0.8237133764664799,
                8.4,
                "galaxy",
                11.0,
                "CVn",
            ),
            DeepSkyObject("M57", "Ring Nebula", 4.946193286981851, 0.5764647986412071, 8.8, "nebula", 1.5, "Lyr"),
        )

    val orbital: List<OrbitalElements> =
        listOf(
            OrbitalElements("SUN", "Sun", 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, null, 0xFFFFD700, -26.7),
            OrbitalElements(
                "EARTH",
                "Earth",
                1.0,
                0.0167086,
                0.0,
                -11.26064,
                102.9372,
                100.46435,
                8.78779,
                0.9856091,
                null,
                0xFF00FF00,
                -3.0,
            ),
            OrbitalElements(
                "MERCURY",
                "Mercury",
                0.38709893,
                0.20563069,
                7.00487,
                48.33167,
                29.12478,
                252.33145,
                174.875,
                4.09233445,
                4879.0,
                0xFFA9A9A9,
                -0.42,
            ),
            OrbitalElements(
                "VENUS",
                "Venus",
                0.72333199,
                0.00677323,
                3.39471,
                76.68069,
                54.88378,
                181.975,
                50.41053,
                1.60213034,
                12104.0,
                0xFFFFE0B0,
                -4.4,
            ),
            OrbitalElements(
                "MARS",
                "Mars",
                1.52366231,
                0.09341233,
                1.85061,
                49.57854,
                286.4623,
                355.453,
                19.41216,
                0.52402068,
                6792.0,
                0xFFFF4500,
                -0.5,
            ),
            OrbitalElements(
                "JUPITER",
                "Jupiter",
                5.20336301,
                0.04839266,
                1.30530,
                100.55615,
                273.8777,
                34.40438,
                20.0202,
                0.08308529,
                139820.0,
                0xFFFFDAB9,
                -9.4,
            ),
            OrbitalElements(
                "SATURN",
                "Saturn",
                9.53707032,
                0.05386179,
                2.48446,
                113.71504,
                339.3939,
                49.94432,
                317.020,
                0.03344414,
                116460.0,
                0xFFF0E68C,
                -8.9,
            ),
            OrbitalElements(
                "URANUS",
                "Uranus",
                19.19126393,
                0.04725744,
                0.76986,
                74.22988,
                96.73436,
                313.23218,
                142.2386,
                0.01172834,
                50724.0,
                0xFFADD8E6,
                -7.1,
            ),
            OrbitalElements(
                "NEPTUNE",
                "Neptune",
                30.06896348,
                0.00859048,
                1.76917,
                131.72169,
                272.8461,
                304.88003,
                260.31224,
                0.00598103,
                49244.0,
                0xFF4169E1,
                -6.9,
            ),
        )
}
