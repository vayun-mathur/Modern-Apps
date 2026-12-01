package com.vayunmathur.astronomy.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Sanity tests for the built-in fallback catalogs: these are what the app
 * shows when the bundled JSON assets cannot be read, so their shape and
 * cross-references must hold on their own.
 */
class BuiltInCatalogsTest {
    @Test
    fun `brightest built-in star is Sirius and named stars come first`() {
        val stars = BuiltInCatalogs.stars
        assertEquals("Sirius", stars.first().properName)
        assertEquals(-1.44, stars.first().mag)
        // The named stars come first and are all bright.
        val named = stars.takeWhile { it.properName != null }
        assertTrue(named.size >= 20)
        assertTrue(named.all { it.mag < 3.0 })
        assertTrue(stars.all { it.ra in 0.0..(2 * Math.PI) })
        assertTrue(stars.all { it.dec in -Math.PI / 2..Math.PI / 2 })
    }

    @Test
    fun `filler stars are deterministic and complete the catalog`() {
        val stars = BuiltInCatalogs.stars
        val namedCount = stars.takeWhile { it.properName != null }.size
        assertEquals(namedCount + 4000, stars.size)
        val filler = stars.dropWhile { it.properName != null }
        assertTrue(filler.all { it.name == null && it.properName == null })
        assertEquals((100 until 4100).toList(), filler.map { it.id })
        assertTrue(filler.all { it.mag in 3.5..6.5 })
        // Unique ids across the whole catalog.
        assertEquals(stars.size, stars.map { it.id }.toSet().size)
    }

    @Test
    fun `constellation lines only reference built-in stars`() {
        val starIds = BuiltInCatalogs.stars.map { it.id }.toSet()
        assertTrue(BuiltInCatalogs.constellations.isNotEmpty())
        for (constellation in BuiltInCatalogs.constellations) {
            assertTrue(constellation.lines.isNotEmpty(), constellation.abbr)
            for (line in constellation.lines) {
                assertEquals(2, line.size)
                assertTrue(line.all { it in starIds }, "${constellation.abbr}: $line")
            }
        }
        assertTrue(BuiltInCatalogs.constellations.any { it.abbr == "Ori" && it.name == "Orion" })
    }

    @Test
    fun `named fallback stars sit at their real J2000 positions`() {
        // Reference RA/Dec (radians, J2000) for the named fallback stars.
        // These are the same objects the bundled catalog/stars.json ships;
        // the fallback renders/searches them whenever an asset read fails,
        // so a fallback position degrees away from the real star puts the
        // label (and every alt-az derived from it) on empty sky. Sirius,
        // for example, was stored 57.9 degrees from its real position.
        val reference =
            mapOf(
                "Sirius" to (1.7677953696021995 to -0.291751258517685),
                "Canopus" to (1.6753053519997292 to -0.9197127748902675),
                "Arcturus" to (3.7335290285420872 to 0.33479621805862125),
                "Vega" to (4.873563095509031 to 0.6769031163973025),
                "Capella" to (1.381816412648801 to 0.8028163926341112),
                "Rigel" to (1.3724303693276385 to -0.143145630755865),
                "Procyon" to (2.004083041242831 to 0.09119333187796),
                "Betelgeuse" to (1.5497291183713153 to 0.12927763169419373),
                "Achernar" to (0.42635506591376426 to -0.9989698692415762),
                "Agena" to (3.681875660376148 to -1.053708314075195),
                "Altair" to (5.195772105546999 to 0.15478141706831),
                "Aldebaran" to (1.2039308112027507 to 0.2881416661221312),
                "Antares" to (4.317105466000638 to -0.4613254705959812),
                "Acrux" to (3.2576512815622607 to -1.1012869028642311),
                "Spica" to (3.5133172180991257 to -0.194801818024575),
                "Pollux" to (2.0303268874812184 to 0.4891494417459975),
                "Fomalhaut" to (6.011133383906492 to -0.5170055514089774),
                "Becrux" to (3.349817026601454 to -1.0417654498397388),
                "Deneb" to (5.416768542177067 to 0.790290982752855),
                "Polaris" to (0.6622870748653336 to 1.5579526129751475),
                "Dubhe" to (2.896065350203451 to 1.0777588446528075),
                "Schedar" to (0.17674488133148336 to 0.9867625763100912),
                "Caph" to (0.040025852830323276 to 1.0323584043676326),
                "Nunki" to (4.953529829382003 to -0.4589643844760175),
                "Rigil Kentaurus" to (3.838179211777228 to -1.0617531757704175),
                "Castor" to (1.983558270234413 to 0.5565554130270287),
                "Mimosa" to (3.349817026601454 to -1.0417654498397388),
            )
        val maxSepRad = Math.toRadians(0.25)
        val byProperName =
            BuiltInCatalogs.stars
                .filter { it.properName != null }
                .associateBy { it.properName }
        assertEquals(reference.keys, byProperName.keys)
        for ((name, ref) in reference) {
            val star = byProperName.getValue(name)
            val sep =
                com.vayunmathur.astronomy.domain.engine.CoordinateTransforms.angularDistanceRad(
                    com.vayunmathur.astronomy.domain.engine
                        .RaDec(star.ra, star.dec),
                    com.vayunmathur.astronomy.domain.engine
                        .RaDec(ref.first, ref.second),
                )
            assertTrue(sep < maxSepRad, "$name is ${Math.toDegrees(sep)} deg from its real position")
        }
    }

    @Test
    fun `messier fallback objects sit at their real J2000 positions`() {
        // Same check for the deep-sky fallback: M31's RA carried a stray
        // * 2 * PI factor that put it 41.4 degrees from the Andromeda
        // Galaxy, and M13/M51/M57 were each several degrees off.
        val reference =
            mapOf(
                "M31" to (0.1864011641129944 to 0.7202746930177839),
                "M42" to (1.462971630935939 to -0.09409244530426629),
                "M45" to (0.990474350506782 to 0.4209158197157165),
                "M13" to (4.3706535128442 to 0.6363470452771326),
                "M51" to (3.5337786084884306 to 0.8237133764664799),
                "M57" to (4.946193286981851 to 0.5764647986412071),
            )
        val maxSepRad = Math.toRadians(0.25)
        val byId = BuiltInCatalogs.messier.associateBy { it.id }
        assertEquals(reference.keys, byId.keys)
        for ((id, ref) in reference) {
            val obj = byId.getValue(id)
            val sep =
                com.vayunmathur.astronomy.domain.engine.CoordinateTransforms.angularDistanceRad(
                    com.vayunmathur.astronomy.domain.engine
                        .RaDec(obj.ra, obj.dec),
                    com.vayunmathur.astronomy.domain.engine
                        .RaDec(ref.first, ref.second),
                )
            assertTrue(sep < maxSepRad, "$id is ${Math.toDegrees(sep)} deg from its real position")
        }
    }

    @Test
    fun `messier fallback holds the bright showpieces`() {
        val byId = BuiltInCatalogs.messier.associateBy { it.id }
        assertEquals("Andromeda Galaxy", byId["M31"]?.name)
        assertEquals("Orion Nebula", byId["M42"]?.name)
        assertNotNull(byId["M45"])
        assertTrue(BuiltInCatalogs.messier.all { it.mag < 9.0 })
        assertTrue(BuiltInCatalogs.messier.all { it.ra in 0.0..(2 * Math.PI) })
    }

    @Test
    fun `orbital fallback has the sun earth and planets in order`() {
        val orbital = BuiltInCatalogs.orbital
        assertEquals("SUN", orbital.first().id)
        val earth = orbital.firstOrNull { it.id == "EARTH" }
        assertNotNull(earth)
        assertEquals(1.0, earth.a)
        val ids = orbital.map { it.id }
        for (planet in listOf("MERCURY", "VENUS", "MARS", "JUPITER", "SATURN")) {
            assertTrue(planet in ids, planet)
        }
        // Semi-major axes grow with distance from the Sun.
        val byId = orbital.associateBy { it.id }
        val solarOrder = listOf("MERCURY", "VENUS", "EARTH", "MARS", "JUPITER", "SATURN")
        val axes = solarOrder.map { byId.getValue(it).a }
        assertEquals(axes, axes.sorted())
        assertTrue(orbital.drop(1).all { it.e in 0.0..1.0 })
    }
}
