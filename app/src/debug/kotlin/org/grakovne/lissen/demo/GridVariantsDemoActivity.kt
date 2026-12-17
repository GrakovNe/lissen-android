package org.grakovne.lissen.demo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.grakovne.lissen.common.ColorScheme
import org.grakovne.lissen.ui.theme.LissenTheme

class GridVariantsDemoActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    val variant = GridVariant.fromTag(intent.getStringExtra("variant"))
    val initialColumns = intent.getIntExtra("columns", -1)
    val initialGroup = intent.getStringExtra("group")

    setContent {
      LissenTheme(colorSchemePreference = ColorScheme.DARK, materialYouEnabled = false) {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background,
        ) {
          GridVariantsDemo(
            variant = variant,
            initialColumns = initialColumns,
            initialGroup = initialGroup,
          )
        }
      }
    }
  }
}

internal enum class GridVariant(
  val tag: String,
  val title: String,
  val description: String,
  val adjustableColumns: Boolean,
  val defaultColumns: Int,
) {
  CLASSIC(
    tag = "v1",
    title = "V1 · Классический",
    description = "Обложка + название под ней (до 2 строк). Колонки регулируются.",
    adjustableColumns = true,
    defaultColumns = 3,
  ),
  COVERS_ONLY(
    tag = "v2",
    title = "V2 · Только обложки",
    description = "Без текста, как просили в #573: ребёнок выбирает по картинке. Колонки регулируются.",
    adjustableColumns = true,
    defaultColumns = 4,
  ),
  PROGRESS(
    tag = "v3",
    title = "V3 · С прогрессом",
    description = "Полоса прогресса на обложке, название и автор под ней. 3 колонки.",
    adjustableColumns = false,
    defaultColumns = 3,
  ),
  DENSE(
    tag = "v4",
    title = "V4 · Плотный",
    description = "Максимальная плотность: 6 колонок, без названий. Для больших библиотек.",
    adjustableColumns = false,
    defaultColumns = 6,
  ),
  KIDS(
    tag = "v5",
    title = "V5 · Крупные плитки",
    description = "2 огромные обложки без текста — большие цели для маленьких пальцев.",
    adjustableColumns = false,
    defaultColumns = 2,
  ),
  OVERLAY(
    tag = "v6",
    title = "V6 · Заголовок поверх",
    description = "Название поверх обложки на градиентной подложке. 3 колонки.",
    adjustableColumns = false,
    defaultColumns = 3,
  ),
  GROUPED(
    tag = "v7",
    title = "V7 · Группировка в гриде",
    description =
      "Группы — плитки в той же сетке; тап открывает книги группы в том же гриде, " +
        "назад — чипом. Pete Marlow пуст: подсказка внутри.",
    adjustableColumns = true,
    defaultColumns = 3,
  ),
  SEARCH(
    tag = "v8",
    title = "V8 · Поиск в гриде",
    description = "Ячейка несёт автора и серию: поиск по автору опознаваем.",
    adjustableColumns = false,
    defaultColumns = 3,
  ),
  ;

  companion object {
    fun fromTag(tag: String?): GridVariant = entries.firstOrNull { it.tag == tag } ?: CLASSIC
  }
}

@Composable
private fun GridVariantsDemo(
  variant: GridVariant,
  initialColumns: Int,
  initialGroup: String?,
) {
  var columns by
    rememberSaveable {
      mutableStateOf(
        if (initialColumns in 2..6) initialColumns else variant.defaultColumns,
      )
    }

  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .systemBarsPadding()
        .testTag("gridVariantsDemo"),
  ) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
      Text(
        text = variant.title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground,
      )

      Text(
        text = variant.description,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        modifier = Modifier.padding(top = 2.dp),
      )

      if (variant.adjustableColumns) {
        Row(
          modifier = Modifier.padding(top = 10.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          (2..6).forEach { count ->
            ColumnPickerItem(
              count = count,
              selected = count == columns,
              onSelect = { columns = count },
            )
          }
        }
      }
    }

    Box(modifier = Modifier.weight(1f)) {
      when (variant) {
        GridVariant.CLASSIC -> ClassicGridVariant(columns = columns)
        GridVariant.COVERS_ONLY -> CoversOnlyGridVariant(columns = columns)
        GridVariant.PROGRESS -> ProgressGridVariant()
        GridVariant.DENSE -> DenseGridVariant()
        GridVariant.KIDS -> KidsGridVariant()
        GridVariant.OVERLAY -> OverlayGridVariant()
        GridVariant.GROUPED -> GroupedGridDemo(columns = columns, initialGroup = initialGroup)
        GridVariant.SEARCH -> SearchGridDemo()
      }
    }
  }
}

@Composable
private fun ColumnPickerItem(
  count: Int,
  selected: Boolean,
  onSelect: () -> Unit,
) {
  Surface(
    color =
      if (selected) {
        MaterialTheme.colorScheme.primary
      } else {
        MaterialTheme.colorScheme.surfaceContainer
      },
    contentColor =
      if (selected) {
        MaterialTheme.colorScheme.onPrimary
      } else {
        MaterialTheme.colorScheme.onSurface
      },
    shape = RoundedCornerShape(50),
    modifier = Modifier.clickable(onClick = onSelect),
  ) {
    Text(
      text = "$count",
      style = MaterialTheme.typography.labelLarge,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
  }
}
