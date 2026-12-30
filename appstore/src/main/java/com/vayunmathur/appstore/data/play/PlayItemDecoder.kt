package com.vayunmathur.appstore.data.play

/**
 * Decoded raw Google Play `Item` node before projection to [PlayApp] or [PlayStreamCluster].
 */
internal data class DecodedItem(
    val id: String = "",
    val type: Int = 0,
    val title: String = "",
    val subtitle: String = "",
    val creator: String = "",
    val descriptionHtml: String = "",
    val promotionalDescription: String = "",
    val offerType: Int = 0,
    val isFree: Boolean = false,
    val iconUrl: String = "",
    val coverUrl: String = "",
    val screenshots: List<String> = emptyList(),
    val sectionScreenshots: List<String> = emptyList(),
    val browseUrl: String = "",
    val nextPageUrl: String = "",
    val subItems: List<DecodedItem> = emptyList(),
    val rating: PlayRating = PlayRating(),
    val privacyPolicyUrl: String = "",
    val contentRating: String = "",
    val appDetails: DecodedAppDetails = DecodedAppDetails(),
) {
    /** Projects this decoded Play `Item` into a [PlayApp] metadata record. */
    fun toPlayApp(): PlayApp {
        val allScreenshots = screenshots.ifEmpty { sectionScreenshots }
        return PlayApp(
            packageName = id,
            displayName = title,
            shortDescription = promotionalDescription,
            description = descriptionHtml,
            iconUrl = iconUrl,
            coverUrl = coverUrl,
            screenshots = allScreenshots,
            developerName = appDetails.developerName.ifBlank { creator },
            categoryName = appDetails.categoryName,
            versionName = appDetails.versionName,
            versionCode = appDetails.versionCode,
            size = appDetails.size,
            offerType = offerType,
            isFree = isFree,
            changes = appDetails.changes,
            targetSdk = appDetails.targetSdk,
            rating = rating,
            installs = appDetails.installs,
            updatedOn = appDetails.updatedOn,
            contentRating = contentRating,
            privacyPolicyUrl = privacyPolicyUrl,
            containsAds = appDetails.containsAds,
            permissions = appDetails.permissions,
            certificateSha256s = appDetails.certificateSha256s,
        )
    }
}

/** Decoded `AppDetails` sub-message attached to a Play `Item`. */
internal data class DecodedAppDetails(
    val developerName: String = "",
    val versionCode: Long = 0L,
    val versionName: String = "",
    val size: Long = 0L,
    val permissions: List<String> = emptyList(),
    val installs: Long = 0L,
    val changes: String = "",
    val updatedOn: String = "",
    val certificateSha256s: List<String> = emptyList(),
    val containsAds: Boolean = false,
    val targetSdk: Int = 0,
    val categoryName: String = "",
)

/**
 * Pure-Kotlin protobuf decoder for Google Play `Item`, `AppDetails`, `ListResponse`, and
 * `SearchResponse` messages.
 */
internal object PlayItemDecoder {
    private const val ITEM_TYPE_APP = 1

    // Item field numbers
    private const val F_ITEM_ID = 1
    private const val F_ITEM_TYPE = 3
    private const val F_ITEM_TITLE = 5
    private const val F_ITEM_CREATOR = 6
    private const val F_ITEM_DESC_HTML = 7
    private const val F_ITEM_OFFER = 8
    private const val F_ITEM_IMAGE = 10
    private const val F_ITEM_SUB_ITEM = 11
    private const val F_ITEM_CONTAINER_META = 12
    private const val F_ITEM_DETAILS = 13
    private const val F_ITEM_AGGREGATE_RATING = 14
    private const val F_ITEM_ANNOTATIONS = 15
    private const val F_ITEM_SUBTITLE = 22
    private const val F_ITEM_PROMO_DESC = 27
    private const val F_ITEM_CONTENT_RATING = 50

    // Offer field numbers
    private const val F_OFFER_MICROS = 1
    private const val F_OFFER_TYPE = 8

    // Image field numbers and imageType values
    private const val F_IMAGE_TYPE = 1
    private const val F_IMAGE_DIMENSION_GROUP = 2
    private const val F_IMAGE_URL = 5
    private const val F_IMAGE_URL_ALT = 28
    private const val IMAGE_TYPE_SCREENSHOT = 1
    private const val IMAGE_TYPE_COVER = 2
    private const val IMAGE_TYPE_ICON = 4

    // ContainerMetadata / DocumentDetails / ContentRating
    private const val F_CONTAINER_BROWSE_URL = 1
    private const val F_CONTAINER_NEXT_PAGE_URL = 2
    private const val F_DOC_DETAILS_APP = 1
    private const val F_CONTENT_RATING_TITLE = 1

    // AggregateRating
    private const val F_RATING_STAR = 2
    private const val F_RATING_ONE_STAR = 4
    private const val F_RATING_TWO_STAR = 5
    private const val F_RATING_THREE_STAR = 6
    private const val F_RATING_FOUR_STAR = 7
    private const val F_RATING_FIVE_STAR = 8

    // Annotations -> SectionImage -> ImageContainer -> Image
    private const val F_ANNOTATIONS_PRIVACY_URL = 18
    private const val F_ANNOTATIONS_SECTION_IMAGE = 94
    private const val F_SECTION_IMAGE_CONTAINER = 1
    private const val F_IMAGE_CONTAINER_IMAGE = 4

    // AppDetails
    private const val F_APP_DEV_NAME = 1
    private const val F_APP_VERSION_CODE = 3
    private const val F_APP_VERSION_STRING = 4
    private const val F_APP_DOWNLOAD_SIZE = 9
    private const val F_APP_PERMISSION = 10
    private const val F_APP_INFO_DOWNLOAD = 13
    private const val F_APP_RECENT_CHANGES = 15
    private const val F_APP_UPDATED_ON = 16
    private const val F_APP_CERT_SET = 22
    private const val F_APP_INSTALL_NOTES = 30
    private const val F_APP_TARGET_SDK = 32
    private const val F_APP_CATEGORY_NAME = 48
    private const val F_CERT_SET_SHA256 = 2

    private val INSTALL_SEPARATORS = Regex("[,\\.\\s]+")
    private val DIGITS_REGEX = Regex("\\d+")

    private class ItemAcc {
        var id = ""
        var type = 0
        var title = ""
        var subtitle = ""
        var creator = ""
        var descriptionHtml = ""
        var promotionalDescription = ""
        var hasOffer = false
        var offerType = 0
        var isFree = false
        var iconUrl = ""
        var coverUrl = ""
        val screenshots = mutableListOf<String>()
        val sectionScreenshots = mutableListOf<String>()
        var browseUrl = ""
        var nextPageUrl = ""
        val subItems = mutableListOf<DecodedItem>()
        var rating = PlayRating()
        var privacyPolicyUrl = ""
        var contentRating = ""
        var appDetails = DecodedAppDetails()

        fun build(): DecodedItem =
            DecodedItem(
                id = id,
                type = type,
                title = title,
                subtitle = subtitle,
                creator = creator,
                descriptionHtml = descriptionHtml,
                promotionalDescription = promotionalDescription,
                offerType = offerType,
                isFree = isFree,
                iconUrl = iconUrl,
                coverUrl = coverUrl,
                screenshots = screenshots,
                sectionScreenshots = sectionScreenshots,
                browseUrl = browseUrl,
                nextPageUrl = nextPageUrl,
                subItems = subItems,
                rating = rating,
                privacyPolicyUrl = privacyPolicyUrl,
                contentRating = contentRating,
                appDetails = appDetails,
            )
    }

    private class AppDetailsAcc {
        var developerName = ""
        var versionCode = 0L
        var versionName = ""
        var size = 0L
        val permissions = mutableListOf<String>()
        var installs = 0L
        var changes = ""
        var updatedOn = ""
        val certificateSha256s = mutableListOf<String>()
        var containsAds = false
        var targetSdk = 0
        var categoryName = ""

        fun build(): DecodedAppDetails =
            DecodedAppDetails(
                developerName = developerName,
                versionCode = versionCode,
                versionName = versionName,
                size = size,
                permissions = permissions,
                installs = installs,
                changes = changes,
                updatedOn = updatedOn,
                certificateSha256s = certificateSha256s,
                containsAds = containsAds,
                targetSdk = targetSdk,
                categoryName = categoryName,
            )
    }

    /** Decodes a Play `Item` message from [reader]. */
    fun decodeItem(reader: ProtoReader): DecodedItem {
        val acc = ItemAcc()
        reader.forEachField { field, wire ->
            if (!readItemBasicField(reader, field, wire, acc) &&
                !readItemStructuredField(reader, field, wire, acc)
            ) {
                reader.skipField(field, wire)
            }
        }
        return acc.build()
    }

    /** Converts root `ListResponse` item(s) into a [PlayStreamBundle]. */
    fun listItemsToStreamBundle(rootItems: List<DecodedItem>): PlayStreamBundle {
        val primary = rootItems.firstOrNull() ?: return PlayStreamBundle()
        val clusters = mutableListOf<PlayStreamCluster>()
        var nextPage = primary.nextPageUrl

        for (root in rootItems) {
            if (nextPage.isBlank() && root.nextPageUrl.isNotBlank()) {
                nextPage = root.nextPageUrl
            }
            collectClustersFromRoot(root, clusters)
        }
        if (nextPage.isBlank()) {
            nextPage = clusters.firstOrNull { it.nextPageUrl.isNotBlank() }?.nextPageUrl.orEmpty()
        }
        return PlayStreamBundle(
            title = primary.title,
            nextPageUrl = nextPage,
            clusters = clusters,
        )
    }

    /** Converts `SearchResponse` items and `nextPageUrl` into a [PlayStreamBundle]. */
    fun searchItemsToStreamBundle(
        items: List<DecodedItem>,
        nextPageUrl: String,
    ): PlayStreamBundle {
        val clusters = mutableListOf<PlayStreamCluster>()
        val directApps = mutableListOf<PlayApp>()
        for (item in items) {
            if (item.type == ITEM_TYPE_APP && item.id.isNotBlank()) {
                directApps += item.toPlayApp()
            } else {
                collectClustersFromRoot(item, clusters)
            }
        }
        if (directApps.isNotEmpty()) {
            clusters.add(0, PlayStreamCluster(apps = directApps))
        }
        val resolvedNext =
            nextPageUrl.ifBlank {
                items.firstOrNull { it.nextPageUrl.isNotBlank() }?.nextPageUrl.orEmpty()
            }
        return PlayStreamBundle(
            title = items.firstOrNull()?.title.orEmpty(),
            nextPageUrl = resolvedNext,
            clusters = clusters,
        )
    }

    private fun collectClustersFromRoot(
        root: DecodedItem,
        out: MutableList<PlayStreamCluster>,
    ) {
        val directApps =
            root.subItems
                .filter { it.type == ITEM_TYPE_APP && it.id.isNotBlank() }
                .map { it.toPlayApp() }
        if (directApps.isNotEmpty()) {
            out +=
                PlayStreamCluster(
                    title = root.title,
                    subtitle = root.subtitle,
                    nextPageUrl = root.nextPageUrl,
                    browseUrl = root.browseUrl,
                    apps = directApps,
                )
            return
        }
        for (child in root.subItems) {
            val childApps =
                child.subItems
                    .filter { it.type == ITEM_TYPE_APP && it.id.isNotBlank() }
                    .map { it.toPlayApp() }
            if (childApps.isNotEmpty() || child.title.isNotBlank() || child.nextPageUrl.isNotBlank()) {
                out +=
                    PlayStreamCluster(
                        title = child.title,
                        subtitle = child.subtitle,
                        nextPageUrl = child.nextPageUrl,
                        browseUrl = child.browseUrl,
                        apps = childApps,
                    )
            }
        }
    }

    private fun readItemBasicField(
        reader: ProtoReader,
        field: Int,
        wire: Int,
        acc: ItemAcc,
    ): Boolean {
        if (field == F_ITEM_TYPE && wire == ProtoWire.VARINT) {
            acc.type = reader.readVarint32()
            return true
        }
        if (wire != ProtoWire.LEN) return false
        return when (field) {
            F_ITEM_ID -> {
                acc.id = reader.readString()
                true
            }
            F_ITEM_TITLE -> {
                acc.title = reader.readString()
                true
            }
            F_ITEM_CREATOR -> {
                acc.creator = reader.readString()
                true
            }
            F_ITEM_DESC_HTML -> {
                acc.descriptionHtml = reader.readString()
                true
            }
            F_ITEM_SUBTITLE -> {
                acc.subtitle = reader.readString()
                true
            }
            F_ITEM_PROMO_DESC -> {
                acc.promotionalDescription = reader.readString()
                true
            }
            else -> false
        }
    }

    private fun readItemStructuredField(
        reader: ProtoReader,
        field: Int,
        wire: Int,
        acc: ItemAcc,
    ): Boolean {
        if (wire != ProtoWire.LEN) return false
        return when (field) {
            F_ITEM_OFFER -> {
                readOffer(reader, acc)
                true
            }
            F_ITEM_IMAGE -> {
                readImageIntoAcc(reader, acc)
                true
            }
            F_ITEM_SUB_ITEM -> {
                reader.readMessage { acc.subItems += decodeItem(this) }
                true
            }
            F_ITEM_CONTAINER_META -> {
                readContainerMetadata(reader, acc)
                true
            }
            F_ITEM_DETAILS -> {
                readDocumentDetails(reader, acc)
                true
            }
            F_ITEM_AGGREGATE_RATING -> {
                reader.readMessage { acc.rating = decodeAggregateRating(this) }
                true
            }
            F_ITEM_ANNOTATIONS -> {
                readAnnotations(reader, acc)
                true
            }
            F_ITEM_CONTENT_RATING -> {
                readContentRating(reader, acc)
                true
            }
            else -> false
        }
    }

    private fun readOffer(
        reader: ProtoReader,
        acc: ItemAcc,
    ) {
        var micros = 0L
        var offerType = 0
        reader.readMessage {
            forEachField { f, w ->
                when {
                    f == F_OFFER_MICROS && w == ProtoWire.VARINT -> micros = readVarint64()
                    f == F_OFFER_TYPE && w == ProtoWire.VARINT -> offerType = readVarint32()
                    else -> skipField(f, w)
                }
            }
        }
        if (!acc.hasOffer) {
            acc.hasOffer = true
            acc.offerType = offerType
            acc.isFree = micros == 0L
        }
    }

    private fun readImageIntoAcc(
        reader: ProtoReader,
        acc: ItemAcc,
    ) {
        val (type, url) = decodeImage(reader)
        if (url.isBlank()) return
        when (type) {
            IMAGE_TYPE_ICON -> if (acc.iconUrl.isBlank()) acc.iconUrl = url
            IMAGE_TYPE_COVER -> if (acc.coverUrl.isBlank()) acc.coverUrl = url
            IMAGE_TYPE_SCREENSHOT -> acc.screenshots += url
        }
    }

    private fun decodeImage(reader: ProtoReader): Pair<Int, String> {
        var imageType = 0
        var imageUrl = ""
        var imageUrlAlt = ""
        reader.readMessage {
            forEachField { f, w ->
                when {
                    f == F_IMAGE_TYPE && w == ProtoWire.VARINT -> imageType = readVarint32()
                    f == F_IMAGE_DIMENSION_GROUP && w == ProtoWire.START_GROUP ->
                        readGroup(F_IMAGE_DIMENSION_GROUP) {
                            forEachField { gf, gw -> skipField(gf, gw) }
                        }
                    f == F_IMAGE_URL && w == ProtoWire.LEN -> imageUrl = readString()
                    f == F_IMAGE_URL_ALT && w == ProtoWire.LEN -> imageUrlAlt = readString()
                    else -> skipField(f, w)
                }
            }
        }
        return imageType to imageUrl.ifBlank { imageUrlAlt }
    }

    private fun readContainerMetadata(
        reader: ProtoReader,
        acc: ItemAcc,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                when {
                    f == F_CONTAINER_BROWSE_URL && w == ProtoWire.LEN -> acc.browseUrl = readString()
                    f == F_CONTAINER_NEXT_PAGE_URL && w == ProtoWire.LEN -> acc.nextPageUrl = readString()
                    else -> skipField(f, w)
                }
            }
        }
    }

    private fun readDocumentDetails(
        reader: ProtoReader,
        acc: ItemAcc,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                if (f == F_DOC_DETAILS_APP && w == ProtoWire.LEN) {
                    readMessage { acc.appDetails = decodeAppDetails(this) }
                } else {
                    skipField(f, w)
                }
            }
        }
    }

    private fun decodeAggregateRating(reader: ProtoReader): PlayRating {
        var avg = 0f
        var one = 0L
        var two = 0L
        var three = 0L
        var four = 0L
        var five = 0L
        reader.forEachField { f, w ->
            when {
                f == F_RATING_STAR && w == ProtoWire.FIXED32 -> avg = reader.readFloat()
                f == F_RATING_ONE_STAR && w == ProtoWire.VARINT -> one = reader.readVarint64()
                f == F_RATING_TWO_STAR && w == ProtoWire.VARINT -> two = reader.readVarint64()
                f == F_RATING_THREE_STAR && w == ProtoWire.VARINT -> three = reader.readVarint64()
                f == F_RATING_FOUR_STAR && w == ProtoWire.VARINT -> four = reader.readVarint64()
                f == F_RATING_FIVE_STAR && w == ProtoWire.VARINT -> five = reader.readVarint64()
                else -> reader.skipField(f, w)
            }
        }
        return PlayRating(avg, one, two, three, four, five)
    }

    private fun readAnnotations(
        reader: ProtoReader,
        acc: ItemAcc,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                when {
                    f == F_ANNOTATIONS_PRIVACY_URL && w == ProtoWire.LEN ->
                        acc.privacyPolicyUrl = readString()
                    f == F_ANNOTATIONS_SECTION_IMAGE && w == ProtoWire.LEN ->
                        readSectionImage(this, acc.sectionScreenshots)
                    else -> skipField(f, w)
                }
            }
        }
    }

    private fun readSectionImage(
        reader: ProtoReader,
        out: MutableList<String>,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                if (f == F_SECTION_IMAGE_CONTAINER && w == ProtoWire.LEN) {
                    readImageContainer(this, out)
                } else {
                    skipField(f, w)
                }
            }
        }
    }

    private fun readImageContainer(
        reader: ProtoReader,
        out: MutableList<String>,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                if (f == F_IMAGE_CONTAINER_IMAGE && w == ProtoWire.LEN) {
                    val (_, url) = decodeImage(this)
                    if (url.isNotBlank()) out += url
                } else {
                    skipField(f, w)
                }
            }
        }
    }

    private fun readContentRating(
        reader: ProtoReader,
        acc: ItemAcc,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                if (f == F_CONTENT_RATING_TITLE && w == ProtoWire.LEN) {
                    acc.contentRating = readString()
                } else {
                    skipField(f, w)
                }
            }
        }
    }

    private fun decodeAppDetails(reader: ProtoReader): DecodedAppDetails {
        val acc = AppDetailsAcc()
        reader.forEachField { f, w ->
            if (!readAppDetailsCore(reader, f, w, acc) &&
                !readAppDetailsMeta(reader, f, w, acc)
            ) {
                reader.skipField(f, w)
            }
        }
        return acc.build()
    }

    private fun readAppDetailsCore(
        reader: ProtoReader,
        f: Int,
        w: Int,
        acc: AppDetailsAcc,
    ): Boolean =
        when {
            f == F_APP_DEV_NAME && w == ProtoWire.LEN -> {
                acc.developerName = reader.readString()
                true
            }
            f == F_APP_VERSION_CODE && w == ProtoWire.VARINT -> {
                acc.versionCode = reader.readVarint64()
                true
            }
            f == F_APP_VERSION_STRING && w == ProtoWire.LEN -> {
                acc.versionName = reader.readString()
                true
            }
            f == F_APP_DOWNLOAD_SIZE && w == ProtoWire.VARINT -> {
                acc.size = reader.readVarint64()
                true
            }
            f == F_APP_PERMISSION && w == ProtoWire.LEN -> {
                acc.permissions += reader.readString()
                true
            }
            f == F_APP_INFO_DOWNLOAD && w == ProtoWire.LEN -> {
                acc.installs = parseInstalls(reader.readString())
                true
            }
            else -> false
        }

    private fun readAppDetailsMeta(
        reader: ProtoReader,
        f: Int,
        w: Int,
        acc: AppDetailsAcc,
    ): Boolean =
        when {
            f == F_APP_RECENT_CHANGES && w == ProtoWire.LEN -> {
                acc.changes = reader.readString()
                true
            }
            f == F_APP_UPDATED_ON && w == ProtoWire.LEN -> {
                acc.updatedOn = reader.readString()
                true
            }
            f == F_APP_CERT_SET && w == ProtoWire.LEN -> {
                readCertificateSet(reader, acc.certificateSha256s)
                true
            }
            f == F_APP_INSTALL_NOTES && w == ProtoWire.LEN -> {
                reader.readString()
                acc.containsAds = true
                true
            }
            f == F_APP_TARGET_SDK && w == ProtoWire.VARINT -> {
                acc.targetSdk = reader.readVarint32()
                true
            }
            f == F_APP_CATEGORY_NAME && w == ProtoWire.LEN -> {
                acc.categoryName = reader.readString()
                true
            }
            else -> false
        }

    private fun readCertificateSet(
        reader: ProtoReader,
        out: MutableList<String>,
    ) {
        reader.readMessage {
            forEachField { f, w ->
                if (f == F_CERT_SET_SHA256 && w == ProtoWire.LEN) {
                    val sha = readString()
                    if (sha.isNotBlank()) out += sha
                } else {
                    skipField(f, w)
                }
            }
        }
    }

    internal fun parseInstalls(raw: String): Long {
        val stripped = raw.replace(INSTALL_SEPARATORS, "")
        return DIGITS_REGEX.find(stripped)?.value?.toLongOrNull() ?: 0L
    }
}
