package com.vayunmathur.parentalcontrols.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnforcementTest {

    private val launchable = setOf("com.example.game", "com.example.video", "com.example.reader")

    @Test
    fun downtimeBlocksLaunchableAppsWithNoRuleRow() {
        // The pre-fix enforcer iterated only the rules table, so an app the parent
        // had never touched was never blocked by downtime. It must be.
        val plan = decideEnforcement(
            EnforcementInput(launchablePackages = launchable, downtimeActive = true),
        )
        assertEquals(launchable, plan.keys)
        assertTrue(plan.values.all { it == EnforcementReason.Downtime })
    }

    @Test
    fun downtimeAndSchoolExemptOnlyApprovedApps() {
        val rules = listOf(
            AppRestriction("com.example.reader", allowedInDowntime = true),
            AppRestriction("com.example.game", dailyLimitMinutes = 30),
        )
        val downtime = decideEnforcement(
            EnforcementInput(launchable, rules, downtimeActive = true),
        )
        assertNull(downtime["com.example.reader"])
        assertEquals(EnforcementReason.Downtime, downtime["com.example.game"])
        assertEquals(EnforcementReason.Downtime, downtime["com.example.video"])

        val school = decideEnforcement(
            EnforcementInput(launchable, rules, schoolTimeActive = true),
        )
        assertNull(school["com.example.reader"])
        assertEquals(EnforcementReason.SchoolTime, school["com.example.video"])
    }

    @Test
    fun bedtimeBlocksOnlyFlaggedApps() {
        val rules = listOf(AppRestriction("com.example.game", blockedAtBedtime = true))
        val plan = decideEnforcement(
            EnforcementInput(launchable, rules, bedtimeActive = true),
        )
        assertEquals(mapOf("com.example.game" to EnforcementReason.Bedtime), plan)
    }

    @Test
    fun deviceLimitBlocksEveryLaunchableApp() {
        val plan = decideEnforcement(
            EnforcementInput(launchablePackages = launchable, deviceOverBudget = true),
        )
        assertEquals(launchable, plan.keys)
        assertTrue(plan.values.all { it == EnforcementReason.DailyLimit })
    }

    @Test
    fun precedenceIsBedtimeThenDowntimeThenSchoolThenDeviceThenApp() {
        val rules = listOf(
            AppRestriction("com.example.game", blockedAtBedtime = true),
            AppRestriction("com.example.reader", dailyLimitMinutes = 30, allowedInDowntime = true),
        )
        val all = EnforcementInput(
            launchablePackages = launchable,
            restrictions = rules,
            bedtimeActive = true,
            downtimeActive = true,
            schoolTimeActive = true,
            deviceOverBudget = true,
            reachedPackages = setOf("com.example.video", "com.example.reader"),
        )
        val plan = decideEnforcement(all)
        assertEquals(EnforcementReason.Bedtime, plan["com.example.game"])
        assertEquals(EnforcementReason.Downtime, plan["com.example.video"])
        // Approved for windows but over the device budget: device limit still applies.
        assertEquals(EnforcementReason.DailyLimit, plan["com.example.reader"])

        val noWindows = decideEnforcement(
            all.copy(
                bedtimeActive = false, downtimeActive = false,
                schoolTimeActive = false, deviceOverBudget = false,
            ),
        )
        assertEquals(EnforcementReason.AppLimit, noWindows["com.example.reader"])
        // video carries a spent mark but no cap (its rule is gone): the mark governs nothing.
        assertNull(noWindows["com.example.video"])
        assertNull(noWindows["com.example.game"])
    }

    @Test
    fun spentMarkWithoutACapBlocksNothing() {
        // Regression: the observer trips at 30 min, LimitState marks the app spent, and the
        // parent then removes the cap. AppLimits.sync unregisters the observer for the removed
        // cap, but the mark stays in the per-day scratch state until midnight — it must not
        // keep the now-uncapped app blocked for the rest of the day.
        val reached = setOf("com.example.game")
        // Rule row deleted entirely (the editor deletes a row with no restriction left).
        assertTrue(
            decideEnforcement(
                EnforcementInput(launchable, restrictions = emptyList(), reachedPackages = reached),
            ).isEmpty(),
        )
        // Rule row kept for another restriction, cap removed: that restriction still applies,
        // the retired cap does not.
        val bedtimeOnly = listOf(
            AppRestriction("com.example.game", dailyLimitMinutes = null, blockedAtBedtime = true),
        )
        assertTrue(
            decideEnforcement(
                EnforcementInput(launchable, bedtimeOnly, reachedPackages = reached),
            ).isEmpty(),
        )
        assertEquals(
            EnforcementReason.Bedtime,
            decideEnforcement(
                EnforcementInput(
                    launchable, bedtimeOnly, bedtimeActive = true, reachedPackages = reached,
                ),
            )["com.example.game"],
        )
        // And a package that still carries its cap stays blocked by its spent mark.
        val capped = listOf(AppRestriction("com.example.game", dailyLimitMinutes = 30))
        assertEquals(
            EnforcementReason.AppLimit,
            decideEnforcement(
                EnforcementInput(launchable, capped, reachedPackages = reached),
            )["com.example.game"],
        )
    }

    @Test
    fun restrictedAppOutsideLaunchableListStaysGoverned() {
        val rules = listOf(AppRestriction("com.example.hidden", blockedAtBedtime = true))
        val plan = decideEnforcement(
            EnforcementInput(launchablePackages = launchable, restrictions = rules, bedtimeActive = true),
        )
        assertEquals(EnforcementReason.Bedtime, plan["com.example.hidden"])
    }

    @Test
    fun nothingActiveBlocksNothing() {
        val rules = listOf(
            AppRestriction("com.example.game", dailyLimitMinutes = 30, blockedAtBedtime = true),
        )
        assertTrue(
            decideEnforcement(EnforcementInput(launchable, rules)).isEmpty(),
        )
    }

    @Test
    fun exemptPackagesAreNeverBlockedEvenWithRuleRows() {
        // Stale rule rows for the launcher, dialer and Settings must govern nothing:
        // downtime's allow-list would otherwise block all three, bedtime the launcher.
        val rules = listOf(
            AppRestriction("com.android.settings", dailyLimitMinutes = 5),
            AppRestriction("com.example.launcher", blockedAtBedtime = true),
            AppRestriction("com.example.dialer", dailyLimitMinutes = 5),
        )
        val exempt = setOf("com.android.settings", "com.example.launcher", "com.example.dialer")
        val scope = launchable + exempt
        val plan = decideEnforcement(
            EnforcementInput(
                launchablePackages = scope,
                restrictions = rules,
                bedtimeActive = true,
                downtimeActive = true,
                deviceOverBudget = true,
                reachedPackages = exempt,
                exemptPackages = exempt,
            ),
        )
        assertEquals(launchable, plan.keys)
        assertTrue(exempt.none { it in plan })
    }

    @Test
    fun bonusExtendsBudgetAndSpentTestUsesIt() {
        assertEquals(45, effectiveBudgetMinutes(30, listOf(15)))
        assertEquals(30, effectiveBudgetMinutes(30, emptyList()))
        assertTrue(budgetSpent(usedMinutes = 45, budgetMinutes = 45))
        assertTrue(!budgetSpent(usedMinutes = 44, budgetMinutes = 45))
    }
}
