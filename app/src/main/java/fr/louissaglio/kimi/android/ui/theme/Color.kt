package fr.louissaglio.kimi.android.ui.theme

import androidx.compose.ui.graphics.Color

// From the web client's stylesheet. The light primary is the web's darker --blue2: brand
// blue #1783ff fails WCAG AA (3.7:1) against a white onPrimary.
internal val KimiBlueLightPrimary = Color(0xFF0F6FE0) // 4.8:1 on white
internal val KimiBlueLightContainer = Color(0xFFE8F3FF)
internal val KimiBlueLightOnContainer = Color(0xFF0A4FA3) // 7.0:1 on the container

internal val KimiBlueDarkPrimary = Color(0xFF58A6FF)
internal val KimiBlueDarkOnPrimary = Color(0xFF00315F) // 5.2:1 pair
internal val KimiBlueDarkContainer = Color(0xFF1C2A3A)
internal val KimiBlueDarkOnContainer = Color(0xFFBDD8FF) // 9.9:1 on the container

internal val KimiSuccessLight = Color(0xFF0E7A38)
internal val KimiSuccessDark = Color(0xFF3FB950)

// Amber, not error red: a suspended swarm task is rate-limited and requeued. Also used as
// label text on surfaceVariant (WCAG AA: 4.6:1 light, 4.8:1 dark).
internal val KimiWarningLight = Color(0xFF8A5A00)
internal val KimiWarningDark = Color(0xFFE3B341)

// Each content color passes WCAG AA for normal text on its container.
internal val KimiDiffAddedLightContainer = Color(0xFFDFF2E1)
internal val KimiDiffAddedLightContent = KimiSuccessLight // 4.6:1 on the container
internal val KimiDiffRemovedLightContainer = Color(0xFFFBEBE9)
internal val KimiDiffRemovedLightContent = Color(0xFFBA1A1A) // M3 light error, 5.6:1
internal val KimiDiffAddedDarkContainer = Color(0xFF14281B)
internal val KimiDiffAddedDarkContent = KimiSuccessDark // 6.1:1 on the container
internal val KimiDiffRemovedDarkContainer = Color(0xFF2B1513)
internal val KimiDiffRemovedDarkContent = Color(0xFFF2B8B5) // M3 dark error, 10.1:1
