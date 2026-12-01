package it.cargogiri.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.cargogiri.R
import kotlinx.coroutines.delay

val PandoliLime = Color(0xFFCEE300)

/** Schermata di apertura con il logo Pandoli. Dura circa un secondo e mezzo, poi chiama [onFine]. */
@Composable
fun IntroScreen(onFine: () -> Unit) {
    val entrata = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrata.animateTo(1f, tween(600))
        delay(900)
        onFine()
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PandoliLime)
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(R.drawable.pandoli_logo),
            contentDescription = "Pandoli",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .alpha(entrata.value)
                .scale(0.92f + 0.08f * entrata.value)
        )
        Spacer(Modifier.height(28.dp))
        Text(
            "CargoGiri",
            color = Color.Black,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.alpha(entrata.value)
        )
        Text(
            "consegne in cargo bike",
            color = Color.Black.copy(alpha = 0.7f),
            fontSize = 14.sp,
            modifier = Modifier.alpha(entrata.value)
        )
    }
}
