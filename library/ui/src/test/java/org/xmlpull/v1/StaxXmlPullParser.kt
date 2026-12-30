package org.xmlpull.v1

import java.io.IOException
import java.io.InputStream
import java.io.Reader
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

/** Lightweight test-only [XmlPullParser] backed by JDK StAX ([XMLInputFactory]). */
class StaxXmlPullParser : XmlPullParser {
    private var namespaceAware: Boolean = false
    private var processDocdecl: Boolean = false
    private var reader: XMLStreamReader? = null
    private var currentEventType: Int = XmlPullParser.START_DOCUMENT
    private var currentDepth: Int = 0
    private var encoding: String? = null

    @Throws(XmlPullParserException::class)
    override fun setFeature(
        name: String,
        state: Boolean,
    ) {
        when (name) {
            XmlPullParser.FEATURE_PROCESS_NAMESPACES -> namespaceAware = state
            XmlPullParser.FEATURE_PROCESS_DOCDECL -> processDocdecl = state
            else -> if (state) throw XmlPullParserException("Unsupported feature: $name", this, null)
        }
    }

    override fun getFeature(name: String): Boolean =
        when (name) {
            XmlPullParser.FEATURE_PROCESS_NAMESPACES -> namespaceAware
            XmlPullParser.FEATURE_PROCESS_DOCDECL -> processDocdecl
            else -> false
        }

    @Throws(XmlPullParserException::class)
    override fun setProperty(
        name: String,
        value: Any?,
    ) {
        throw XmlPullParserException("Unsupported property: $name", this, null)
    }

    override fun getProperty(name: String): Any? = null

    @Throws(XmlPullParserException::class)
    override fun setInput(input: Reader?) {
        reset(null)
        if (input == null) return
        try {
            reader = createInputFactory().createXMLStreamReader(input)
        } catch (e: XMLStreamException) {
            throw XmlPullParserException(e.message, this, e)
        }
    }

    @Throws(XmlPullParserException::class)
    override fun setInput(
        inputStream: InputStream?,
        inputEncoding: String?,
    ) {
        requireNotNull(inputStream) { "inputStream == null" }
        reset(inputEncoding)
        try {
            val factory = createInputFactory()
            reader =
                if (inputEncoding != null) {
                    factory.createXMLStreamReader(inputStream, inputEncoding)
                } else {
                    factory.createXMLStreamReader(inputStream)
                }
        } catch (e: XMLStreamException) {
            throw XmlPullParserException(e.message, this, e)
        }
    }

    private fun reset(inputEncoding: String?) {
        reader = null
        currentEventType = XmlPullParser.START_DOCUMENT
        currentDepth = 0
        encoding = inputEncoding
    }

    private fun createInputFactory(): XMLInputFactory =
        XMLInputFactory.newInstance().apply {
            setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, namespaceAware)
            setProperty(XMLInputFactory.IS_COALESCING, true)
            setProperty(XMLInputFactory.SUPPORT_DTD, processDocdecl)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        }

    override fun getInputEncoding(): String? = encoding ?: reader?.characterEncodingScheme

    @Throws(XmlPullParserException::class)
    override fun defineEntityReplacementText(
        entityName: String,
        replacementText: String,
    ) {
        throw XmlPullParserException("Entity replacement not supported", this, null)
    }

    override fun getNamespaceCount(depth: Int): Int =
        if (currentEventType == XmlPullParser.START_TAG) reader?.namespaceCount ?: 0 else 0

    override fun getNamespacePrefix(pos: Int): String? =
        reader?.getNamespacePrefix(pos)?.takeIf { it.isNotEmpty() }

    override fun getNamespaceUri(pos: Int): String? = reader?.getNamespaceURI(pos)

    override fun getNamespace(prefix: String?): String? = reader?.getNamespaceURI(prefix ?: "")

    override fun getDepth(): Int = currentDepth

    override fun getPositionDescription(): String = "event=$currentEventType @$lineNumber:$columnNumber"

    override fun getLineNumber(): Int = reader?.location?.lineNumber ?: -1

    override fun getColumnNumber(): Int = reader?.location?.columnNumber ?: -1

    @Throws(XmlPullParserException::class)
    override fun isWhitespace(): Boolean {
        if (currentEventType != XmlPullParser.TEXT) {
            throw XmlPullParserException("isWhitespace() only valid on TEXT", this, null)
        }
        val content = text ?: return true
        return content.all { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
    }

    override fun getText(): String? = if (currentEventType == XmlPullParser.TEXT) reader?.text else null

    override fun getTextCharacters(holderForStartAndLength: IntArray): CharArray? {
        val stream = reader
        if (currentEventType != XmlPullParser.TEXT || stream == null) {
            holderForStartAndLength[0] = -1
            holderForStartAndLength[1] = -1
            return null
        }
        holderForStartAndLength[0] = stream.textStart
        holderForStartAndLength[1] = stream.textLength
        return stream.textCharacters
    }

    override fun getNamespace(): String? {
        if (currentEventType != XmlPullParser.START_TAG && currentEventType != XmlPullParser.END_TAG) {
            return null
        }
        if (!namespaceAware) return XmlPullParser.NO_NAMESPACE
        return reader?.namespaceURI ?: XmlPullParser.NO_NAMESPACE
    }

    override fun getName(): String? {
        if (currentEventType != XmlPullParser.START_TAG && currentEventType != XmlPullParser.END_TAG) {
            return null
        }
        val stream = reader ?: return null
        val local = stream.localName
        if (namespaceAware) return local
        val prefix = stream.prefix
        return if (prefix.isNullOrEmpty()) local else "$prefix:$local"
    }

    override fun getPrefix(): String? {
        if (!namespaceAware ||
            (currentEventType != XmlPullParser.START_TAG && currentEventType != XmlPullParser.END_TAG)
        ) {
            return null
        }
        return reader?.prefix?.takeIf { it.isNotEmpty() }
    }

    override fun isEmptyElementTag(): Boolean = false

    override fun getAttributeCount(): Int =
        if (currentEventType == XmlPullParser.START_TAG) reader?.attributeCount ?: -1 else -1

    override fun getAttributeNamespace(index: Int): String {
        val stream = requireStartTag()
        if (!namespaceAware) return XmlPullParser.NO_NAMESPACE
        return stream.getAttributeNamespace(index) ?: XmlPullParser.NO_NAMESPACE
    }

    override fun getAttributeName(index: Int): String {
        val stream = requireStartTag()
        val local = stream.getAttributeLocalName(index)
        if (namespaceAware) return local
        val prefix = stream.getAttributePrefix(index)
        return if (prefix.isNullOrEmpty()) local else "$prefix:$local"
    }

    override fun getAttributePrefix(index: Int): String? {
        val stream = requireStartTag()
        if (!namespaceAware) return null
        return stream.getAttributePrefix(index)?.takeIf { it.isNotEmpty() }
    }

    override fun getAttributeType(index: Int): String =
        requireStartTag().getAttributeType(index) ?: "CDATA"

    override fun isAttributeDefault(index: Int): Boolean =
        !requireStartTag().isAttributeSpecified(index)

    override fun getAttributeValue(index: Int): String = requireStartTag().getAttributeValue(index)

    override fun getAttributeValue(
        namespace: String?,
        name: String?,
    ): String? {
        val stream = reader ?: return null
        if (currentEventType != XmlPullParser.START_TAG || name == null) return null
        for (i in 0 until stream.attributeCount) {
            if (getAttributeName(i) == name && (namespace == null || getAttributeNamespace(i) == namespace)) {
                return stream.getAttributeValue(i)
            }
        }
        return null
    }

    private fun requireStartTag(): XMLStreamReader {
        val stream = reader
        if (currentEventType != XmlPullParser.START_TAG || stream == null) {
            throw IndexOutOfBoundsException()
        }
        return stream
    }

    override fun getEventType(): Int = currentEventType

    @Throws(XmlPullParserException::class, IOException::class)
    override fun next(): Int {
        val stream =
            reader ?: throw XmlPullParserException("setInput() must be called before next()", this, null)
        if (currentEventType == XmlPullParser.END_DOCUMENT) return XmlPullParser.END_DOCUMENT
        if (currentEventType == XmlPullParser.END_TAG) currentDepth--
        return try {
            advanceStream(stream)
        } catch (e: XMLStreamException) {
            if (currentDepth > 0 && isPrematureEof(e)) {
                finishDocument()
            } else {
                throw XmlPullParserException(e.message, this, e)
            }
        }
    }

    private fun advanceStream(stream: XMLStreamReader): Int {
        while (stream.hasNext()) {
            val mapped = mapStaxEvent(stream.next(), stream)
            if (mapped != null) return mapped
        }
        return finishDocument()
    }

    private fun mapStaxEvent(
        stax: Int,
        stream: XMLStreamReader,
    ): Int? =
        when (stax) {
            XMLStreamConstants.START_ELEMENT -> {
                currentDepth++
                currentEventType = XmlPullParser.START_TAG
                XmlPullParser.START_TAG
            }
            XMLStreamConstants.END_ELEMENT -> {
                currentEventType = XmlPullParser.END_TAG
                XmlPullParser.END_TAG
            }
            XMLStreamConstants.CHARACTERS,
            XMLStreamConstants.CDATA,
            XMLStreamConstants.SPACE,
            ->
                if (currentDepth > 0 && stream.textLength > 0) {
                    currentEventType = XmlPullParser.TEXT
                    XmlPullParser.TEXT
                } else {
                    null
                }
            XMLStreamConstants.END_DOCUMENT -> finishDocument()
            else -> null
        }

    private fun finishDocument(): Int {
        currentDepth = 0
        currentEventType = XmlPullParser.END_DOCUMENT
        return XmlPullParser.END_DOCUMENT
    }

    private fun isPrematureEof(e: XMLStreamException): Boolean {
        val msg = e.message.orEmpty()
        return msg.contains("XML document structures must start and end within the same entity") ||
            msg.contains("Premature end of file")
    }

    @Throws(XmlPullParserException::class, IOException::class)
    override fun nextToken(): Int = next()

    @Throws(XmlPullParserException::class, IOException::class)
    override fun require(
        type: Int,
        namespace: String?,
        name: String?,
    ) {
        if (type != currentEventType ||
            (namespace != null && namespace != this.namespace) ||
            (name != null && name != this.name)
        ) {
            throw XmlPullParserException("Expected event $type ($namespace, $name)", this, null)
        }
    }

    @Throws(XmlPullParserException::class, IOException::class)
    override fun nextText(): String {
        if (currentEventType != XmlPullParser.START_TAG) {
            fail("Parser must be on START_TAG for nextText()")
        }
        var token = next()
        if (token == XmlPullParser.TEXT) {
            val sb = StringBuilder(text.orEmpty())
            token = next()
            while (token == XmlPullParser.TEXT) {
                sb.append(text.orEmpty())
                token = next()
            }
            if (token != XmlPullParser.END_TAG) fail("TEXT must be followed by END_TAG")
            return sb.toString()
        }
        if (token == XmlPullParser.END_TAG) return ""
        fail("Unexpected event in nextText(): $token")
    }

    private fun fail(message: String): Nothing = throw XmlPullParserException(message, this, null)

    @Throws(XmlPullParserException::class, IOException::class)
    override fun nextTag(): Int {
        var token = next()
        if (token == XmlPullParser.TEXT && isWhitespace()) token = next()
        if (token != XmlPullParser.START_TAG && token != XmlPullParser.END_TAG) {
            throw XmlPullParserException("Expected START_TAG or END_TAG", this, null)
        }
        return token
    }
}
