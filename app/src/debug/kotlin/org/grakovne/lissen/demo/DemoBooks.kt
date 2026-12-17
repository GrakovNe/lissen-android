package org.grakovne.lissen.demo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class DemoBook(
  val title: String,
  val author: String,
  val series: String?,
  val colorA: Color,
  val colorB: Color,
  val design: Int,
  val progress: Float,
  val completed: Boolean = false,
)

internal object DemoBooks {
  private val titles =
    listOf(
      "The Quiet Lighthouse",
      "Moon Bakery",
      "Captain Puffin",
      "The Sleepy Volcano",
      "Marmalade Skies",
      "Winter in Willow Park",
      "The Robot Who Sang",
      "Pancake Planet",
      "Lost in the Botanical Garden",
      "The Dragon's Nap",
      "Starlight Ferry",
      "Howl Wolf Home",
      "The Telescope Cat",
      "Bubble Submarine",
      "Grumpy Cloud's Day Off",
      "The Library of Dreams",
      "Snowfox",
      "The Clockwork Garden",
      "Meeli and the Big Wind",
      "Turtle Rocket Club",
      "The Invisible Tree",
      "Night Market Mice",
      "The Brave Little Balloon",
      "Song of the Sea Otter",
      "The Bamboo Boat",
      "Echo Canyon",
      "The Paper Kite War",
      "Lullaby for a Storm",
      "The Singing Cactus",
      "Marshmallow Clouds",
      "The Third Star",
      "Fossil Hunters",
      "The Moon Fair",
      "Penguin Post Office",
      "The Whispering Woods",
      "Copper Kettle",
      "The Sky Gardener",
      "Night Train to Nowhere",
      "The Candy Comet",
      "Otterly Impossible",
      "The Glass Whale",
      "Sunflower Secret",
      "The Balloon Baker",
      "Winter's Whiskers",
      "The Comet Catchers",
      "Maple Street Mysteries",
      "The Dream Lantern",
      "Sea Glass Stories",
    )

  private val authors =
    listOf(
      "Martha Ellison",
      "Tomas Ridge",
      "Ada Wrenfield",
      "Pete Marlow",
      "Sana Iqbal",
      "Jonas Kerr",
      "Ivy Larkspur",
      "Ola Lindstrom",
    )

  val list: List<DemoBook> =
    titles.mapIndexed { index, title ->
      val hue = (index * 53) % 360
      DemoBook(
        title = title,
        author = authors[index % authors.size],
        series =
          when (index % 3) {
            0 -> "Willow Park Tales"
            1 -> "North Cape Stories"
            else -> null
          },
        colorA = Color.hsv(hue.toFloat(), 0.62f, 0.72f),
        colorB = Color.hsv(((hue + 45) % 360).toFloat(), 0.78f, 0.38f),
        design = index % 4,
        progress = if (index % 4 == 3) 0f else 0.12f + ((index * 17) % 70) / 100f,
      )
    }
}

@Composable
internal fun DemoCover(
  book: DemoBook,
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 8.dp,
  showTitle: Boolean = true,
  titleFontSize: TextUnit = 15.sp,
) {
  val shape = RoundedCornerShape(cornerRadius)

  Box(
    modifier =
      modifier
        .aspectRatio(1f)
        .clip(shape)
        .background(book.colorB),
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      drawCoverArt(book)
    }

    if (showTitle) {
      Column(
        modifier =
          Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text(
          text = book.title,
          color = Color.White,
          fontSize = titleFontSize,
          lineHeight = titleFontSize * 1.25,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
          maxLines = 4,
          overflow = TextOverflow.Ellipsis,
        )

        if (titleFontSize >= 14.sp) {
          Text(
            text = book.author,
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

private fun DrawScope.drawCoverArt(book: DemoBook) {
  val w = size.width
  val h = size.height
  val min = size.minDimension

  drawRect(
    brush =
      Brush.linearGradient(
        colors = listOf(book.colorA, book.colorB),
      ),
  )

  when (book.design) {
    0 -> {
      drawCircle(
        color = Color.White.copy(alpha = 0.14f),
        radius = min * 0.42f,
        center = Offset(w * 0.88f, h * 0.12f),
      )
      drawCircle(
        color = Color.White.copy(alpha = 0.10f),
        radius = min * 0.30f,
        center = Offset(w * 0.08f, h * 0.92f),
      )
    }

    1 -> {
      drawCircle(
        color = Color.White.copy(alpha = 0.10f),
        radius = min * 0.55f,
        center = Offset(w * 0.5f, h * 1.15f),
      )
      drawCircle(
        color = Color.Black.copy(alpha = 0.10f),
        radius = min * 0.38f,
        center = Offset(w * 0.15f, h * 0.1f),
      )
    }

    2 -> {
      drawRect(
        color = Color.White.copy(alpha = 0.08f),
        topLeft = Offset(0f, h * 0.62f),
        size = Size(w, h * 0.38f),
      )
      drawCircle(
        color = Color.White.copy(alpha = 0.22f),
        radius = min * 0.16f,
        center = Offset(w * 0.72f, h * 0.34f),
      )
    }

    else -> {
      val mountains = Path()
      mountains.moveTo(0f, h)
      mountains.lineTo(w * 0.32f, h * 0.48f)
      mountains.lineTo(w * 0.62f, h)
      mountains.close()
      drawPath(path = mountains, color = Color.Black.copy(alpha = 0.14f))

      val peak = Path()
      peak.moveTo(w * 0.38f, h)
      peak.lineTo(w * 0.74f, h * 0.34f)
      peak.lineTo(w * 1.05f, h)
      peak.close()
      drawPath(path = peak, color = Color.White.copy(alpha = 0.12f))

      drawCircle(
        color = Color.White.copy(alpha = 0.25f),
        radius = min * 0.09f,
        center = Offset(w * 0.2f, h * 0.18f),
      )
    }
  }
}
