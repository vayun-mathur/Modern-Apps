package com.vayunmathur.appstore.data.play

/**
 * Exact HTTP headers required by Google Play's checkin and FDFE endpoints.
 */
object PlayHeaders {
    /** Legacy Finsky User-Agent required by `listTopChartItems`. */
    const val LEGACY_USER_AGENT =
        "Android-Finsky/29.2.15-21 [0] [PR] 426536134 (api=3,versionCode=82921510,sdk=25)"

    private const val DFE_ENCODED_TARGETS =
        "CAESN/qigQYC2AMBFfUbyA7SM5Ij/CvfBoIDgxHqGP8R3xzIBvoQtBKFDZ4HAY4FrwSVMasHBO0O2Q8akgYRAQECAQO7AQEpKZ0CnwEC" +
            "AwRrAQYBr9PPAoK7sQMBAQMCBAkIDAgBAwEDBAICBAUZEgMEBAMLAQEBBQEBAcYBARYED+cBfS8CHQEKkAEMMxcBIQoUDwYHIjd3" +
            "DQ4MFk0JWGYZEREYAQOLAYEBFDMIEYMBAgICAgICOxkCD18LGQKEAcgDBIQBAgGLARkYCy8oBTJlBCUocxQn0QUBDkkGxgNZQq0B" +
            "ZSbeAmIDgAEBOgGtAaMCDAOQAZ4BBIEBKUtQUYYBQscDDxPSARA1oAEHAWmnAsMB2wFyywGLAxol+wImlwOOA80CtwN26A0WjwJV" +
            "bQEJPAH+BRDeAfkHK/ABASEBCSAaHQemAzkaRiu2Ad8BdXeiAwEBGBUBBN4LEIABK4gB2AFLfwECAdoENq0CkQGMBsIBiQEtiwGg" +
            "A1zyAUQ4uwS8AwhsvgPyAcEDF27vApsBHaICGhl3GSKxAR8MC6cBAgItmQYG9QIeywLvAeYBDArLAh8HASI4ELICDVmVBgsY/gHW" +
            "ARtcAsMBpALiAdsBA7QBpAJmIArpByn0AyAKBwHTARIHAX8D+AMBcRIBBbEDmwUBMacCHAciNp0BAQF0OgQLJDuSAh54kwFSP0ee" +
            "AQQ4M5EBQgMEmwFXywFo0gFyWwMcapQBBugBPUW2AVgBKmy3AR6PAbMBGQxrUJECvQR+8gFoWDsYgQNwRSczBRXQAgtRswEW0ALM" +
            "AREYAUEBIG6yATYCRE8OxgER8gMBvQEDRkwLc8MBTwHZAUOnAXiiBakDIbYBNNcCIUmuArIBSakBrgFHKs0EgwV/G3AD0wE6LgEC" +
            "tQJ4xQFwFbUCjQPkBS6vAQqEAUZF3QIM9wEhCoYCQhXsBCyZArQDugIziALWAdIBlQHwBdUErQE6qQaSA4EEIvYBHir9AQVLmgMC" +
            "ApsCKAwHuwgrENsBAjNYswEVmgIt7QJnN4wDEnta+wGfAcUBxgEtEFXQAQWdAUAeBcwBAQM7rAEJATJ0LENrdh73A6UBhAE+qwEe" +
            "ASxLZUMhDREuH0CGARbd7K0GlQo"

    private const val DFE_PHENOTYPE =
        "H4sIAAAAAAAAAB3OO3KjMAAA0KRNuWXukBkBQkAJ2MhgAZb5u2GCwQZbCH_EJ77QHmgvtDtbv-Z9_H63zXXU0NVPB1odlyGy7751Q3Ci" +
            "tlPDvFd8lxhz3tpNmz7P92CFw73zdHU2Ie0Ad2kmR8lxhiErTFLt3RPGfJQHSDy7Clw10bg8kqf2owLokN4SecJTLoSwBnzQSd65" +
            "2_MOf2d1vKBNVedzg4ciPoLz2mQ8efGAgYeLou-l-PXn_7Sna1MfhHuySxt-4esulEDp8Sbq54CPPKjpANW-lkU2IZ0F92LBI-uk" +
            "CKSptqeq1eXU96LD9nZfhKHdtjSWwJqUm_2r6pMHOxk01saVanmNopjX3YxQafC4iC6T55aRbC8nTI98AF_kItIQAJb5EQxnKTO7" +
            "TZDWnr01HVPxelb9A2OWX6poidMWl16K54kcu_jhXw-JSBQkVcD_fPsLSZu6joIBAAA"

    /** Headers sent to Google Auth and device checkin endpoints. */
    fun authHeaders(authData: PlayAuthData): Map<String, String> {
        val profile = authData.deviceProfile()
        return buildMap {
            put("app", "com.google.android.gms")
            put("User-Agent", profile.authUserAgentString)
            if (authData.gsfId.isNotBlank()) {
                put("device", authData.gsfId)
            }
        }
    }

    /** Standard headers sent on every Google Play FDFE request. */
    fun defaultHeaders(authData: PlayAuthData): Map<String, String> {
        val profile = authData.deviceProfile()
        return buildMap {
            put("Authorization", "Bearer ${authData.authToken}")
            put("User-Agent", profile.userAgentString)
            put("X-DFE-Device-Id", authData.gsfId)
            put("Accept-Language", authData.acceptLanguage)
            put("X-DFE-Encoded-Targets", DFE_ENCODED_TARGETS)
            put("X-DFE-Phenotype", DFE_PHENOTYPE)
            put("X-DFE-Client-Id", "am-android-google")
            put("X-DFE-Network-Type", "4")
            put("X-DFE-Content-Filters", "")
            put("X-Limit-Ad-Tracking-Enabled", "false")
            put("X-Ad-Id", "")
            put("X-DFE-UserLanguages", authData.localeTag)
            put("X-DFE-Request-Params", "timeoutMs=4000")
            if (authData.deviceCheckInConsistencyToken.isNotBlank()) {
                put("X-DFE-Device-Checkin-Consistency-Token", authData.deviceCheckInConsistencyToken)
            }
            if (authData.deviceConfigToken.isNotBlank()) {
                put("X-DFE-Device-Config-Token", authData.deviceConfigToken)
            }
            if (authData.dfeCookie.isNotBlank()) {
                put("X-DFE-Cookie", authData.dfeCookie)
            }
            if (profile.mccMnc.isNotBlank()) {
                put("X-DFE-MCCMNC", profile.mccMnc)
            }
        }
    }
}
