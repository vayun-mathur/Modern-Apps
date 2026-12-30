package org.xmlpull.v1

import java.nio.charset.StandardCharsets

/**
 * Test-only [XmlPullParserFactory] replacing the android.jar stub on the host JVM.
 * Loads parser implementations from `META-INF/services/org.xmlpull.v1.XmlPullParserFactory`
 * and defaults to [StaxXmlPullParser].
 */
open class XmlPullParserFactory protected constructor() {
    @JvmField
    protected var classNamesLocation: String? = null

    @JvmField
    protected var features: HashMap<String, Boolean> = HashMap()

    @JvmField
    protected var parserClasses: ArrayList<Class<*>> = ArrayList()

    @JvmField
    protected var serializerClasses: ArrayList<Class<*>> = ArrayList()

    @Throws(XmlPullParserException::class)
    open fun setFeature(
        name: String,
        state: Boolean,
    ) {
        features[name] = state
    }

    open fun getFeature(name: String): Boolean = features[name] == true

    open var isNamespaceAware: Boolean
        get() = getFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES)
        set(awareness) {
            features[XmlPullParser.FEATURE_PROCESS_NAMESPACES] = awareness
        }

    open var isValidating: Boolean
        get() = getFeature(XmlPullParser.FEATURE_VALIDATION)
        set(validating) {
            features[XmlPullParser.FEATURE_VALIDATION] = validating
        }

    @Throws(XmlPullParserException::class)
    open fun newPullParser(): XmlPullParser {
        val cls =
            parserClasses.firstOrNull()
                ?: throw XmlPullParserException("No XmlPullParser classes registered")
        val parser =
            runCatching { cls.getDeclaredConstructor().newInstance() as XmlPullParser }
                .getOrElse { e ->
                    throw XmlPullParserException("Cannot instantiate XmlPullParser: ${e.message}", null, e)
                }
        for ((key, value) in features) {
            if (value ||
                key == XmlPullParser.FEATURE_PROCESS_DOCDECL ||
                key == XmlPullParser.FEATURE_PROCESS_NAMESPACES
            ) {
                parser.setFeature(key, value)
            }
        }
        return parser
    }

    @Throws(XmlPullParserException::class)
    open fun newSerializer(): XmlSerializer =
        throw XmlPullParserException("XmlSerializer is not implemented by the test StAX shim")

    companion object {
        const val PROPERTY_NAME: String = "org.xmlpull.v1.XmlPullParserFactory"
        private const val RESOURCE_NAME: String = "META-INF/services/$PROPERTY_NAME"

        @JvmStatic
        @Throws(XmlPullParserException::class)
        fun newInstance(): XmlPullParserFactory = newInstance(null, null)

        @JvmStatic
        @Throws(XmlPullParserException::class)
        fun newInstance(
            classNames: String?,
            context: Class<*>?,
        ): XmlPullParserFactory {
            val loader = (context ?: XmlPullParserFactory::class.java).classLoader
            val names =
                if (classNames.isNullOrEmpty()) {
                    readServiceResource(loader)
                } else {
                    classNames
                }
            val location =
                if (classNames.isNullOrEmpty()) "resource $RESOURCE_NAME" else "parameter classNames"
            var factory: XmlPullParserFactory? = null
            val parsers = ArrayList<Class<*>>()
            if (!names.isNullOrEmpty()) {
                for (token in names.split(Regex("[,\\s]+"))) {
                    val trimmed = token.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                    try {
                        val cls = Class.forName(trimmed, true, loader)
                        when {
                            XmlPullParserFactory::class.java.isAssignableFrom(cls) ->
                                factory = cls.getDeclaredConstructor().newInstance() as XmlPullParserFactory
                            XmlPullParser::class.java.isAssignableFrom(cls) ->
                                parsers.add(cls)
                        }
                    } catch (e: Exception) {
                        throw XmlPullParserException("Failed loading $trimmed: $e", null, e)
                    }
                }
            }
            val resolved = factory ?: XmlPullParserFactory()
            if (parsers.isEmpty()) parsers.add(StaxXmlPullParser::class.java)
            resolved.parserClasses = parsers
            resolved.classNamesLocation = location
            return resolved
        }

        private fun readServiceResource(loader: ClassLoader?): String? {
            val stream = loader?.getResourceAsStream(RESOURCE_NAME) ?: return null
            return runCatching {
                stream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    lines
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .joinToString(",")
                }
            }.getOrNull()
        }
    }
}
