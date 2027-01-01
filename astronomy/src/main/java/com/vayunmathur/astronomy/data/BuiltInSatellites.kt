package com.vayunmathur.astronomy.data

import com.vayunmathur.astronomy.data.model.SatelliteEntry

/** Small built-in satellite fallback used when `catalog/satellites.json` is unavailable. */
internal object BuiltInSatellites {
    val satellites: List<SatelliteEntry> =
        listOf(
            SatelliteEntry(
                noradId = 25544,
                name = "ISS (ZARYA)",
                category = "station",
                stdMag = -1.8,
                stationKept = true,
                epochDate = "2026-12-31",
                tleLine1 = "1 25544U 98067A   26365.95635041  .00007205  00000+0  13367-3 0  9991",
                tleLine2 = "2 25544  51.6329  41.1918 0006380 189.2133 170.8740 15.50086949602413",
            ),
            SatelliteEntry(
                noradId = 48274,
                name = "CSS (TIANHE)",
                category = "station",
                stdMag = -1.0,
                stationKept = true,
                epochDate = "2026-12-31",
                tleLine1 = "1 48274U 21035A   26365.04557779  .00329729  00000+0  38735-2 0  9991",
                tleLine2 = "2 48274  41.4685 205.6682 0006085 176.0161 184.0726 15.59539226323918",
            ),
            SatelliteEntry(
                noradId = 20580,
                name = "Hubble (HST)",
                category = "telescope",
                stdMag = 1.5,
                stationKept = false,
                epochDate = "2026-12-31",
                tleLine1 = "1 20580U 90037B   26365.81654604  .00005204  00000+0  15260-3 0  9997",
                tleLine2 = "2 20580  28.4718 167.7763 0002113 171.9187 188.1444 15.32735418818900",
            ),
        )
}
