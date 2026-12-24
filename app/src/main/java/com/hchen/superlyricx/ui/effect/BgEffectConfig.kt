package com.hchen.superlyricx.ui.effect

enum class DeviceType {
    PHONE,
    PAD,
}

internal object BgEffectConfig {
    internal class Config(
        val points: FloatArray,
        val colors1: FloatArray,
        val colors2: FloatArray,
        val colors3: FloatArray,
        val colorInterpPeriod: Float,
        val lightOffset: Float,
        val saturateOffset: Float,
        val pointOffset: Float,
    )

    private val OS3_PHONE_LIGHT = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(1.0f, 0.9f, 0.94f, 1.0f, 1.0f, 0.84f, 0.89f, 1.0f, 0.97f, 0.73f, 0.82f, 1.0f, 0.64f, 0.65f, 0.98f, 1.0f),
        colors2 = floatArrayOf(0.58f, 0.74f, 1.0f, 1.0f, 1.0f, 0.9f, 0.93f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.97f, 0.77f, 0.84f, 1.0f),
        colors3 = floatArrayOf(0.98f, 0.86f, 0.9f, 1.0f, 0.6f, 0.73f, 0.98f, 1.0f, 0.92f, 0.93f, 1.0f, 1.0f, 0.56f, 0.69f, 1.0f, 1.0f),
        colorInterpPeriod = 5.0f,
        lightOffset = 0.1f,
        saturateOffset = 0.2f,
        pointOffset = 0.2f,
    )

    private val OS3_PHONE_DARK = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(0.2f, 0.06f, 0.88f, 0.4f, 0.3f, 0.14f, 0.55f, 0.5f, 0.0f, 0.64f, 0.96f, 0.5f, 0.11f, 0.16f, 0.83f, 0.4f),
        colors2 = floatArrayOf(0.07f, 0.15f, 0.79f, 0.5f, 0.62f, 0.21f, 0.67f, 0.5f, 0.06f, 0.25f, 0.84f, 0.5f, 0.0f, 0.2f, 0.78f, 0.5f),
        colors3 = floatArrayOf(0.58f, 0.3f, 0.74f, 0.4f, 0.27f, 0.18f, 0.6f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f, 0.12f, 0.16f, 0.7f, 0.6f),
        colorInterpPeriod = 8.0f,
        lightOffset = 0.0f,
        saturateOffset = 0.17f,
        pointOffset = 0.4f,
    )

    private val OS3_SUNSET_LIGHT = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(1.0f, 0.86f, 0.78f, 1.0f, 0.98f, 0.78f, 0.82f, 1.0f, 1.0f, 0.82f, 0.70f, 1.0f, 0.95f, 0.80f, 0.90f, 1.0f),
        colors2 = floatArrayOf(1.0f, 0.80f, 0.72f, 1.0f, 1.0f, 0.84f, 0.80f, 1.0f, 1.0f, 0.88f, 0.76f, 1.0f, 0.98f, 0.77f, 0.84f, 1.0f),
        colors3 = floatArrayOf(1.0f, 0.89f, 0.74f, 1.0f, 0.98f, 0.76f, 0.76f, 1.0f, 0.99f, 0.84f, 0.72f, 1.0f, 0.96f, 0.82f, 0.88f, 1.0f),
        colorInterpPeriod = 5.0f,
        lightOffset = 0.08f,
        saturateOffset = 0.18f,
        pointOffset = 0.2f,
    )

    private val OS3_SUNSET_DARK = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(0.48f, 0.12f, 0.26f, 0.45f, 0.44f, 0.18f, 0.07f, 0.42f, 0.36f, 0.09f, 0.38f, 0.45f, 0.45f, 0.16f, 0.09f, 0.40f),
        colors2 = floatArrayOf(0.46f, 0.20f, 0.08f, 0.40f, 0.42f, 0.11f, 0.22f, 0.45f, 0.42f, 0.17f, 0.08f, 0.40f, 0.38f, 0.10f, 0.30f, 0.45f),
        colors3 = floatArrayOf(0.40f, 0.10f, 0.32f, 0.45f, 0.48f, 0.20f, 0.09f, 0.40f, 0.44f, 0.13f, 0.26f, 0.45f, 0.46f, 0.12f, 0.22f, 0.45f),
        colorInterpPeriod = 8.0f,
        lightOffset = 0.0f,
        saturateOffset = 0.15f,
        pointOffset = 0.35f,
    )

    internal fun get(
        deviceType: DeviceType,
        isDark: Boolean,
        isOs3: Boolean,
        theme: BgEffectTheme = BgEffectTheme.DEFAULT,
    ): Config {
        val _unused = deviceType to isOs3
        return if (theme == BgEffectTheme.SUNSET) {
            if (!isDark) OS3_SUNSET_LIGHT else OS3_SUNSET_DARK
        } else {
            if (!isDark) OS3_PHONE_LIGHT else OS3_PHONE_DARK
        }
    }
}
