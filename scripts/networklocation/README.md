# networklocation — offline database build scripts

The three databases `:networklocation` reads are built here. None of them ships in the APK:
at 3.5 GB the old bundle pushed the MAOS factory zip past fastboot's 4 GiB limit, so they are
published to `data.maproj.org` and downloaded to device-protected storage on request.

| Database | Built by | Holds |
| --- | --- | --- |
| `geocoder.db` | [`geodb_build/`](geodb_build/) | Addresses, named streets, POIs and populated places, from an OSM planet dump |
| `wifi-v3.wpsdb` | [`wps_harvest/`](wps_harvest/) | WiFi BSSID → coordinates + accuracy |
| `cells-v3.wpsdb` | [`wps_harvest/`](wps_harvest/) | Cell tower → coordinates + accuracy |

Both are self-contained Rust crates with their own READMEs; start there.

## Rehearse before the planet

Both builders scale from a metro extract to the planet, and both have surprises at scale that
a small extract will not show you. Work up the ladder, recording time and peak memory at each
rung, exactly as `scripts/maps/README.md` prescribes for the map layers:

```
SanFrancisco.osm.pbf   31 MB     seconds
california-latest      1.3 GB    ~80 s,  9.0 M records,  70 MiB
planet-latest          90 GB     hours
```

## Architecture

`geodb_build` reads an `.osm.pbf` natively through `scripts/maps/osm_ingest` with no
intermediate files, runs on Linux and Windows, and indexes addresses, named streets, POIs, and
populated places into `geocoder.db`.

`wps_harvest` builds the offline WiFi (`wifi-v3.wpsdb`) and cell tower (`cells-v3.wpsdb`)
beacon stores in-tree.
