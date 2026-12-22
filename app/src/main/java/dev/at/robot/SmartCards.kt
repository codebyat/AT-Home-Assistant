package dev.at.robot

/* Typed payloads for interactive glassmorphic Smart Cards rendered in FaceView. */
sealed class SmartKind {
    data class Checklist(
        val listName: String,
        val items: List<String>,
    ) : SmartKind()

    data class HomeControls(
        val devices: List<SmartHome.DeviceState>,
    ) : SmartKind()

    data class Weather(
        val place: String,
        val nowTemp: Int,
        val nowSky: String,
        val lowC: Int,
        val highC: Int,
        val rainPct: Int,
        val windKmh: Int,
        val summaryLine: String,
    ) : SmartKind()

    data class Quiz(
        val question: String,
        val options: List<String>,
        val answerIdx: Int,
        val pickedIdx: Int = -1,
    ) : SmartKind()

    object GameMenu : SmartKind()

    data class Game(
        val state: GameState,
    ) : SmartKind()
}
