plugins { id("common-conventions-kmp") }
// Shared FindFamily brain (one app, two shells). See docs/specs/findfamily-spec.md.
// The KMP convention names the everysync namespace; this module overrides it.
kotlin { android { namespace = "com.vayunmathur.findfamily.core" } }
