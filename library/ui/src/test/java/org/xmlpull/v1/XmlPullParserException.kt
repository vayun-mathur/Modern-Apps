package org.xmlpull.v1

/** Test-only [XmlPullParserException] replacing the android.jar stub on the host JVM. */
open class XmlPullParserException : Exception {
    @JvmField
    protected var column: Int = -1

    @JvmField
    protected var detail: Throwable? = null

    @JvmField
    protected var row: Int = -1

    constructor(s: String?) : super(s)

    constructor(msg: String?, parser: XmlPullParser?, chain: Throwable?) : super(msg, chain) {
        detail = chain
        if (parser != null) {
            row = parser.lineNumber
            column = parser.columnNumber
        }
    }

    open fun getColumnNumber(): Int = column

    open fun getDetail(): Throwable? = detail

    open fun getLineNumber(): Int = row
}
