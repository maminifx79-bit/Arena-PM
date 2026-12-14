package ir.projectmanager

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PermissionSetupTest {
    @Test fun onlyMissingRuntimePermissionsForThisDevice() {
        for (api in 28..36) for (bits in 0..7) {
            val hasMic = bits and 1 != 0
            val mic = bits and 2 != 0
            val post = bits and 4 != 0
            val expected = mutableSetOf<String>()
            if (api >= 33 && !post) expected.add("android.permission.POST_NOTIFICATIONS")
            if (hasMic && !mic) expected.add("android.permission.RECORD_AUDIO")
            val actual = runtimeAccess(api,hasMic,mic,post)
            assertEquals(expected,actual.toSet())
            assertEquals(expected.size,actual.size)
        }
    }
}
