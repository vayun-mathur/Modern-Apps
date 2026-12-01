package com.vayunmathur.openassistant.util

import com.vayunmathur.openassistant.domain.JsonExtractor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression: a balanced-but-invalid first brace group must not poison
 * extraction of a valid object later in the same streamed reply.
 * Pre-fix, `largestObject` anchored on the first `{` forever, so the
 * mixed input below returned null and intent inference reported a
 * schema mismatch despite the model having produced valid JSON.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class JsonExtractorSkipInvalidRegressionTest {

    @Test fun invalidFirstObjectDoesNotDropLaterValidObject() {
        assertEquals(
            """{"good":1}""",
            JsonExtractor.largestObject("""noise {"bad":} more {"good":1}"""),
        )
    }

    @Test fun invalidNestedObjectDoesNotDropLaterValidObject() {
        assertEquals(
            """{"good":1}""",
            JsonExtractor.largestObject("""{"outer":{"bad":}} {"good":1}"""),
        )
    }

    @Test fun onlyInvalidObjectsStillYieldNull() {
        assertNull(JsonExtractor.largestObject("""{"a":}"""))
        assertNull(JsonExtractor.largestObject("""{"a":} {"b":}"""))
    }

    @Test fun firstValidObjectStillWins() {
        assertEquals(
            """{"a":1}""",
            JsonExtractor.largestObject("""prefix {"a":1} {"b":2}"""),
        )
    }
}
