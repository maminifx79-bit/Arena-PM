package ir.projectmanager

import java.io.File
import org.json.JSONArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PersianTest {
    @Test fun sharedComparisonCases() {
        val rows = JSONArray(File(System.getProperty("testData"), "normalization-cases.json").readText())
        require(rows.length() >= 60)
        repeat(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val input = row.getString("input")
            assertEquals(row.getString("normalized"), Persian.normalize(input), input)
            assertEquals(row.getString("key"), Persian.key(input), input)
        }
    }
}
