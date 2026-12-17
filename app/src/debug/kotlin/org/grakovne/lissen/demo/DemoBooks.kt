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
)

internal object DemoBooks {
  private val titles =
    listOf(
      "The Quiet Lighthouse" to "Martha Ellison",
      "Moon Bakery" to "Tomas Ridge",
      "Captain Puffin" to "Ada Wrenfield",
      "The Sleepy Volcano" to "Pete Marlow",
      "Marmalade Skies" to "Sana Iqbal",
      "Winter in Willow Park" to "Jonas Kerr",
      "The Robot Who Sang" to "Ivy Larkspur",
      "Pancake Planet" to "Ola Lindstrom",
      "Lost in the Botanical Garden" to "Rui Tanaka",
      "The Dragon's Nap" to "Bea Whitmore",
      "Starlight Ferry" to "Halden Frost",
      "Howl Wolf Home" to "Nadia Voss",
      "The Telescope Cat" to "Felix Arun",
      "Bubble Submarine" to "Cora Bell",
      "Grumpy Cloud's Day Off" to "Marek Toth",
      "The Library of Dreams" to "Ines Delgado",
      "Snowfox" to "Yuki Asano",
      "The Clockwork Garden" to "Abram Sole",
      "Meeli and the Big Wind" to "Kadri Sepp",
      "Turtle Rocket Club" to "Gil Marek",
      "The Invisible Tree" to "Lotta Brandt",
      "Night Market Mice" to "Dev Anand",
      "The Brave Little Balloon" to "Pia Sorensen",
      "Song of the Sea Otter" to "Noa Kahale",
      "The Bamboo Boat" to "Wei Chen",
      "Echo Canyon" to "Rosa Delacroix",
      "The Paper Kite War" to "Sam Okafor",
      "Lullaby for a Storm" to "Elin Varda",
      "The Singing Cactus" to "Miguel Sand",
      "Marshmallow Clouds" to "Tilda Gren",
      "The Third Star" to "Omari Diallo",
      "Fossil Hunters" to "Greta Holm",
      "The Moon Fair" to "Anouk Visser",
      "Penguin Post Office" to "Bram Ijs",
      "The Whispering Woods" to "Hedda Lund",
      "Copper Kettle" to "Ravi Menon",
      "The Sky Gardener" to "Lucia Fenn",
      "Night Train to Nowhere" to "Kaspar Vogt",
      "The Candy Comet" to "Mia Stork",
      "Otterly Impossible" to "Reed Ashby",
      "The Glass Whale" to "Saga Nord",
      "Sunflower Secret" to "Dana Field",
      "The Balloon Baker" to "Pip Marlowe",
      "Winter's Whiskers" to "Elsa Berg",
      "The Comet Catchers" to "Yara Nour",
      "Maple Street Mysteries" to "Owen Tate",
      "The Dream Lantern" to "Mei Lin",
      "Sea Glass Stories" to "Kai Moana",
    )

  val list: List<DemoBook> =
    titles.mapIndexed { index, (title, author) ->
      val hue = (index * 53) % 360
      DemoBook(
        title = title,
        author = author,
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
