package com.jssdevops.weightsync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jssdevops.weightsync.BuildConfig
import com.jssdevops.weightsync.R

object Colors {
    val Background = Color(0xFFE9EDF0)
    val Ink = Color(0xFF12212B)
    val Body = Color(0xFF3D4D58)
    val Muted = Color(0xFF4A5A65)
    val Outline = Color(0xFF8496A1)
    val Divider = Color(0xFFDCE3E7)
    val Blue = Color(0xFF1F4FD8)
    val Red = Color(0xFFB3261E)
    val Warning = Color(0xFFFFD88A)
    val OnWarning = Color(0xFF3F2A00)
}

@OptIn(ExperimentalTextApi::class)
private fun instrumentSans(weight: FontWeight) = Font(
    R.font.instrument_sans,
    weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

private val InstrumentSans =
    FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map(::instrumentSans))

object Type {
    private val base = TextStyle(fontFamily = InstrumentSans, color = Colors.Ink)
    private val semiBold = base.copy(fontWeight = FontWeight.SemiBold)

    val AppName = semiBold.copy(fontSize = 20.sp, lineHeight = 28.sp)
    val Title = semiBold.copy(
        fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.8).sp, lineBreak = LineBreak.Heading,
    )
    val ProblemTitle = Title.copy(
        fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp, color = Colors.OnWarning,
    )
    val Label = semiBold.copy(fontSize = 16.sp, lineHeight = 22.sp)
    val Body = base.copy(fontSize = 16.sp, lineHeight = 24.sp)
    val Muted = base.copy(fontSize = 15.sp, lineHeight = 20.sp, color = Colors.Muted)
    val Small = base.copy(fontSize = 14.sp, lineHeight = 20.sp, color = Colors.Muted)
    val Hero = semiBold.copy(
        fontSize = 96.sp, lineHeight = 92.sp, letterSpacing = (-4).sp, fontFeatureSettings = "tnum",
    )
    val Unit = base.copy(fontWeight = FontWeight.Medium, color = Colors.Muted)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Colors.Blue,
            background = Colors.Background,
            onBackground = Colors.Ink,
            surface = Color.White,
            onSurface = Colors.Ink,
            error = Colors.Red,
        ),
        content = content,
    )
}

/** A full screen that scrolls when large text or a small phone needs it. */
@Composable
fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Colors.Background).safeDrawingPadding()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(start = 24.dp, top = 28.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            content = content,
        )
    }
}

/** Pushes what follows to the bottom of the screen, like `margin-top: auto`. */
@Composable
fun ColumnScope.PushDown() = Spacer(Modifier.weight(1f))

@Composable
fun Header(right: String) {
    val version = stringResource(R.string.version, BuildConfig.VERSION_NAME)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.app_name), Modifier.alignByBaseline(), style = Type.AppName)
            Text(
                BuildConfig.VERSION_NAME,
                Modifier.alignByBaseline().semantics { contentDescription = version },
                style = Type.Small,
                color = Colors.Muted,
            )
        }
        Text(right, style = Type.Muted.copy(fontWeight = FontWeight.Medium))
    }
}

@Composable
fun TitleBlock(title: String, intro: String) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.semantics { heading() }, style = Type.Title)
        Text(intro, style = Type.Body, color = Colors.Body)
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Colors.Blue,
) {
    Button(
        onClick,
        modifier.fillMaxWidth().heightIn(min = 52.dp),
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, style = Type.Label, color = LocalContentColor.current, textAlign = TextAlign.Center)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick,
        modifier.fillMaxWidth().heightIn(min = 52.dp),
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Colors.Ink),
        border = BorderStroke(1.5.dp, if (enabled) Colors.Outline else Colors.Divider),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text, style = Type.Label, color = LocalContentColor.current, textAlign = TextAlign.Center)
    }
}
