package com.vayunmathur.networklocation.service

import android.app.Service
import android.content.Intent
import android.location.Address
import android.location.GeocoderParams
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.android.location.provider.GeocodeProvider
import com.vayunmathur.networklocation.GeocoderNative
import com.vayunmathur.networklocation.intents.ProviderIntentContract
import com.vayunmathur.networklocation.platform.OfflineDatabases
import java.util.Locale

/**
 * System geocoder backed entirely by the offline planet DB — no network. Bound by the
 * framework via the `com.android.location.service.GeocodeProvider` action; the app must be the
 * configured geocode provider (config_geocoderProviderPackageName) and hold INSTALL_LOCATION_PROVIDER.
 *
 * The search itself runs in native Rust ([GeocoderNative]) over the geocoder database, which
 * is downloaded to device-protected storage rather than bundled (see [OfflineDatabases]). The
 * provider contract: return null on success (results appended to `addrs`) or an error string.
 * There is no online fallback, so until the download lands every request reports unavailable.
 */
class GeocodeService : Service() {
    private val lock = Any()
    private var pfd: ParcelFileDescriptor? = null
    private var handle: Long = 0L

    internal val provider: GeocodeProvider by lazy {
        object : GeocodeProvider() {
            override fun onGetFromLocation(
                latitude: Double,
                longitude: Double,
                maxResults: Int,
                params: GeocoderParams,
                addrs: MutableList<Address>,
            ): String? {
                if (maxResults <= 0) return null
                if (!ProviderIntentContract.isValidCoordinate(latitude, longitude)) return null
                val flat =
                    synchronized(lock) {
                        if (!ensureOpenLocked()) return "geocoder database unavailable"
                        GeocoderNative.reverse(handle, latitude, longitude)
                    } ?: return null
                if (flat.size >= GeocoderNative.FIELDS_PER_RESULT) {
                    addrs.add(flat.toAddress(0, params.locale))
                }
                return null
            }

            override fun onGetFromLocationName(
                locationName: String,
                lowerLeftLatitude: Double,
                lowerLeftLongitude: Double,
                upperRightLatitude: Double,
                upperRightLongitude: Double,
                maxResults: Int,
                params: GeocoderParams,
                addrs: MutableList<Address>,
            ): String? {
                if (maxResults <= 0) return null
                val sanitized = ProviderIntentContract.sanitizeLocationQuery(locationName) ?: return null
                val limit = maxResults.coerceIn(1, MAX_RESULTS_CAP)
                val parts = sanitized.split(",").map { it.trim() }.filter { it.isNotEmpty() }

                // A fully structured query is answered from the address index, which is exact.
                // Callers write the street part as "<number> <street>", but the index keys
                // streets by name alone (the house number is a separate column), so retry
                // without a leading house number when the verbatim street misses.
                val flat =
                    synchronized(lock) {
                        if (!ensureOpenLocked()) return "geocoder database unavailable"
                        if (parts.size >= STRUCTURED_PARTS_MIN) {
                            val country = parts[parts.size - 1]
                            val state = parts[parts.size - 2]
                            val city = parts[parts.size - 3]
                            val street = parts[parts.size - 4]
                            GeocoderNative
                                .forward(handle, country, state, city, street, limit)
                                ?.takeIf { it.isNotEmpty() }
                                ?: streetWithoutHouseNumber(street)?.let {
                                    GeocoderNative.forward(handle, country, state, city, it, limit)
                                }
                        } else {
                            // Anything else is treated as a feature name. v2 had no name column, so a
                            // query like "Golden Gate Park" could not be answered at all and this
                            // returned nothing.
                            GeocoderNative.searchName(handle, parts.firstOrNull() ?: sanitized, limit)
                        }
                    } ?: return null

                val stride = GeocoderNative.FIELDS_PER_RESULT
                var base = 0
                while (base + stride <= flat.size && addrs.size < maxResults) {
                    addrs.add(flat.toAddress(base, params.locale))
                    base += stride
                }
                return null
            }
        }
    }

    /** "124 Main St" -> "Main St"; null when there is no leading house-number token. */
    private fun streetWithoutHouseNumber(street: String): String? {
        val firstSpace = street.indexOf(' ')
        if (firstSpace <= 0) return null
        val head = street.substring(0, firstSpace)
        if (!head.all { it.isDigit() } && !(head.length > 1 && head.dropLast(1).all { it.isDigit() })) {
            return null
        }
        return street.substring(firstSpace + 1).trim().takeIf { it.isNotEmpty() }
    }

    override fun onCreate() {
        super.onCreate()
        // Database opening is deferred to ensureOpenLocked() on binder threads so
        // Service.onCreate never blocks the main thread on disk I/O or mmap.
    }

    /**
     * Open the database on first use after it has arrived, and report whether it is usable.
     *
     * The service is bound by the framework for the life of the boot, so it is normally
     * created long before the multi-gigabyte download finishes. Nothing signals completion,
     * so retry here: a single stat on the miss path is far cheaper than a geocode, and it
     * means the geocoder starts answering without waiting for a reboot.
     */
    private fun ensureOpenLocked(): Boolean {
        if (handle == 0L && OfflineDatabases.isPresent(this, OfflineDatabases.GEOCODER)) {
            openDatabaseLocked()
        }
        return handle != 0L
    }

    /**
     * (Re)open the geocoder DB. Safe to call again once a download completes: the previous
     * handle is released first, and a still-absent file just leaves the handle at 0.
     */
    fun openDatabase() {
        synchronized(lock) {
            openDatabaseLocked()
        }
    }

    private fun openDatabaseLocked() {
        closeDatabaseLocked()
        if (!GeocoderNative.available) return
        val fd = OfflineDatabases.openReadOnly(this, OfflineDatabases.GEOCODER) ?: return
        val opened = GeocoderNative.open(fd.fd, 0L, fd.statSize)
        if (opened == 0L) {
            fd.close()
            return
        }
        pfd = fd
        handle = opened
    }

    private fun closeDatabase() {
        synchronized(lock) {
            closeDatabaseLocked()
        }
    }

    private fun closeDatabaseLocked() {
        if (handle != 0L) {
            GeocoderNative.close(handle)
            handle = 0L
        }
        pfd?.close()
        pfd = null
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (!ProviderIntentContract.isValidGeocodeBind(intent)) return null
        return provider.binder
    }

    override fun onDestroy() {
        closeDatabase()
        super.onDestroy()
    }

    private companion object {
        const val MAX_RESULTS_CAP = 50
        const val STRUCTURED_PARTS_MIN = 4
    }

    /**
     * One flat result slice at [base]:
     * `[lat, lon, name, house, street, city, state, country, postcode, kind]`.
     */
    private fun Array<String>.toAddress(
        base: Int,
        locale: Locale,
    ): Address {
        val a = Address(locale)
        a.latitude = this[base + GeocoderNative.F_LAT].toDoubleOrNull() ?: 0.0
        a.longitude = this[base + GeocoderNative.F_LON].toDoubleOrNull() ?: 0.0
        val name = this[base + GeocoderNative.F_NAME]
        val house = this[base + GeocoderNative.F_HOUSE]
        val street = this[base + GeocoderNative.F_STREET]
        val city = this[base + GeocoderNative.F_CITY]
        val state = this[base + GeocoderNative.F_STATE]
        val country = this[base + GeocoderNative.F_COUNTRY]
        val postcode = this[base + GeocoderNative.F_POSTCODE]

        // The first address line is what a user sees. A named feature leads with its name; a
        // plain address leads with "<number> <street>".
        val line =
            when {
                name.isNotEmpty() -> name
                else -> listOf(house, street).filter { it.isNotEmpty() }.joinToString(" ")
            }
        if (line.isNotEmpty()) a.setAddressLine(0, line)
        // featureName is the framework's "what is this place called", so a POI or place name
        // belongs there in preference to the house number.
        val feature = name.ifEmpty { house }
        if (feature.isNotEmpty()) a.featureName = feature
        if (street.isNotEmpty()) a.thoroughfare = street
        if (city.isNotEmpty()) a.locality = city
        if (state.isNotEmpty()) a.adminArea = state
        if (postcode.isNotEmpty()) a.postalCode = postcode
        if (country.isNotEmpty()) a.countryCode = country
        return a
    }
}
