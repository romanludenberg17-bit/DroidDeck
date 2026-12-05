package com.rommyapps.empiredroid

import com.droiddeck.launcher.input.InputLibraries
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class EmpireControlsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun defaultLayoutsPassLibraryValidation() {
        for (steer in listOf("stick", "btn")) {
            EmpireControls.build(context, JSONArray(EmpireControls.DEF_FOOT), JSONArray(EmpireControls.DEF_CAR), steer, 20f / 9f, EmpireControls.CAR)
            val lib = InputLibraries.read(context)
            assertTrue(lib.profiles.any { it.id == EmpireControls.FOOT })
            assertEquals(EmpireControls.CAR, lib.activeId(false))
        }
    }
}
