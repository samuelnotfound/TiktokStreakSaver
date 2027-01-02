package com.samuelnotfound.tiktokstreaksaver

object Preview {
    const val enabled = BuildConfig.OFFLINE_PREVIEW
}

fun MainActivity.seed() {
    if (!Preview.enabled || p.flag("seeded")) return
    p.edit()
        .putBoolean("seeded", true)
        .putString("profile", """{"name":"Alex","username":"sample"}""")
        .apply()
    val t = now()
    val rows =
        listOf("River", "Avery", "Kai", "Weekend plans").mapIndexed { i, name ->
            friend(name.lowercase(), name, i == 3).apply {
                if (i != 3)
                    put("days", listOf(123, 29, 8)[i])
                        .put("active", if (i == 1) t - 20 else t + 9000)
                        .put("end", t + 86400)
                        .put("remaining", 2)
                if (i < 2) put("mine", t)
                if (i == 0) put("theirs", t)
                put("checked", t)
            }
        }
    store.save(rows)
    store.record("2 sent", listOf("River · Confirmed", "Avery · Confirmed"))
}
