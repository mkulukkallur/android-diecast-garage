package com.personal.diecastgarage.scan

/**
 * Canned result used when no API key is saved, so the confirm / edit / save flow can be tried for free.
 * The boxes split the photo into three side-by-side regions.
 */
object DemoScan {
    val result = ScanResult(
        cars = listOf(
            CarGuess("Hot Wheels", "Bone Shaker", "HW Flames", "2023", "matte black with flames",
                "Demo entry (no API key saved)", Confidence.HIGH, Box(20, 250, 330, 750), "Demo"),
            CarGuess("Matchbox", "'16 Ford Mustang", "Matchbox Moving Parts", "", "red",
                "Demo entry (no API key saved)", Confidence.MEDIUM, Box(345, 250, 655, 750), "Demo"),
            CarGuess("Maisto", "", "Fresh Metal", "", "white",
                "Demo entry: shows how an unidentified car looks", Confidence.UNIDENTIFIED, Box(670, 250, 980, 750), "Demo"),
        ),
        costUsd = 0.0,
        log = listOf("Demo scan: canned answer, no API call"),
    )
}
