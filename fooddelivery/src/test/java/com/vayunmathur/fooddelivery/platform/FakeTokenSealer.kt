package com.vayunmathur.fooddelivery.platform

import com.vayunmathur.testsupport.FakeTokenSealing

/** Host-test [TokenSealer] delegating to the shared [FakeTokenSealing] logic. */
class FakeTokenSealer : TokenSealer {
    override fun seal(plain: String): String = FakeTokenSealing.seal(plain)

    override fun unseal(stored: String): String? = FakeTokenSealing.unseal(stored)

    override fun isSealed(stored: String): Boolean = FakeTokenSealing.isSealed(stored)
}
