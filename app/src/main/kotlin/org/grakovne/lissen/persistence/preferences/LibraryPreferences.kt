package org.grakovne.lissen.persistence.preferences

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import org.grakovne.lissen.common.EpisodeOrderingConfiguration
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.common.moshi
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryGridSettings
import org.grakovne.lissen.domain.LibraryType
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryPreferences
  @Inject
  constructor(
    private val store: SecurePreferenceStore,
  ) {
    val preferredLibraryTypeFlow: Flow<LibraryType> =
      store.asFlow(KEY_PREFERRED_LIBRARY_TYPE, ::getPreferredLibraryType)
    val hideCompletedFlow: Flow<Boolean> = store.asFlow(KEY_HIDE_COMPLETED, ::getHideCompleted)

    val libraryGridSettingsFlow: Flow<LibraryGridSettings> = store.asFlow(KEY_LIBRARY_GRID_SETTINGS, ::getLibraryGridSettings)

    val libraryGroupingFlow: Flow<LibraryGrouping> =
      combine(
        store.asFlow(KEY_LIBRARY_GROUPINGS, ::getLibraryGroupings),
        store.asFlow(KEY_PREFERRED_LIBRARY_ID, ::activeLibraryId),
      ) { groupings, libraryId -> groupings.groupingOf(libraryId) }

    val forceCacheFlow: Flow<Boolean> = store.asFlow(CACHE_FORCE_ENABLED, ::isForceCache)
    val episodeOrderingFlow: Flow<Map<String, EpisodeOrderingConfiguration>> =
      store.asFlow(KEY_EPISODE_ORDERING, ::getEpisodeOrderings)

    fun getPreferredLibrary(): Library? {
      val id = activeLibraryId() ?: return null
      val name = getPreferredLibraryName() ?: return null

      return Library(
        id = id,
        title = name,
        type = getPreferredLibraryType(),
      )
    }

    fun savePreferredLibrary(library: Library) {
      store.putString(KEY_PREFERRED_LIBRARY_ID, library.id)
      store.putString(KEY_PREFERRED_LIBRARY_NAME, library.title)
      store.putString(KEY_PREFERRED_LIBRARY_TYPE, library.type.name)
    }

    fun activeLibraryId(): String? = store.getString(KEY_PREFERRED_LIBRARY_ID)

    fun saveLibraryOrdering(configuration: LibraryOrderingConfiguration) {
      val adapter = moshi.adapter(LibraryOrderingConfiguration::class.java)
      store.putString(KEY_PREFERRED_LIBRARY_ORDERING, adapter.toJson(configuration))
    }

    fun getLibraryOrdering(): LibraryOrderingConfiguration {
      val json = store.getString(KEY_PREFERRED_LIBRARY_ORDERING) ?: return LibraryOrderingConfiguration.default
      val adapter = moshi.adapter(LibraryOrderingConfiguration::class.java)
      return adapter.fromJson(json) ?: LibraryOrderingConfiguration.default
    }

    fun getEpisodeOrdering(itemId: String): EpisodeOrderingConfiguration? = getEpisodeOrderings()[itemId]

    fun saveEpisodeOrdering(
      itemId: String,
      configuration: EpisodeOrderingConfiguration,
    ) {
      val updated = getEpisodeOrderings() + (itemId to configuration)
      store.putPerItem(KEY_EPISODE_ORDERING, updated, episodeOrderingEntryAdapter)
    }

    fun clearEpisodeOrdering(itemId: String) {
      val updated = getEpisodeOrderings() - itemId
      store.putPerItem(KEY_EPISODE_ORDERING, updated, episodeOrderingEntryAdapter)
    }

    private fun getEpisodeOrderings(): Map<String, EpisodeOrderingConfiguration> =
      store.getPerItem(KEY_EPISODE_ORDERING, episodeOrderingEntryAdapter)

    fun getHideCompleted(): Boolean = store.getBoolean(KEY_HIDE_COMPLETED, false)

    fun saveHideCompleted(value: Boolean) = store.putBoolean(KEY_HIDE_COMPLETED, value)

    fun getLibraryGridSettings(): LibraryGridSettings {
      val json = store.getString(KEY_LIBRARY_GRID_SETTINGS) ?: return LibraryGridSettings.Default
      return runCatching { gridSettingsAdapter.fromJson(json)?.clamped() }.getOrNull() ?: LibraryGridSettings.Default
    }

    fun saveLibraryGridSettings(settings: LibraryGridSettings) =
      store.putString(KEY_LIBRARY_GRID_SETTINGS, gridSettingsAdapter.toJson(settings.clamped()))

    fun getLibraryGrouping(libraryId: String?): LibraryGrouping = getLibraryGroupings().groupingOf(libraryId)

    fun getLibraryGroupings(): Map<String, LibraryGrouping> = store.getPerItem(KEY_LIBRARY_GROUPINGS, libraryGroupingAdapter)

    fun saveLibraryGrouping(
      libraryId: String,
      value: LibraryGrouping,
    ) = saveLibraryGroupings(getLibraryGroupings() + (libraryId to value))

    fun saveLibraryGroupings(groupings: Map<String, LibraryGrouping>) =
      store.putPerItem(KEY_LIBRARY_GROUPINGS, groupings, libraryGroupingAdapter)

    private fun Map<String, LibraryGrouping>.groupingOf(libraryId: String?): LibraryGrouping =
      libraryId?.let { this[it] }
        ?: store
          .getString(KEY_LEGACY_LIBRARY_GROUPING)
          ?.let { runCatching { LibraryGrouping.valueOf(it) }.getOrNull() }
        ?: LibraryGrouping.NONE

    fun isForceCache(): Boolean = store.getBoolean(CACHE_FORCE_ENABLED, false)

    fun enableForceCache() = store.putBoolean(CACHE_FORCE_ENABLED, true)

    fun disableForceCache() = store.putBoolean(CACHE_FORCE_ENABLED, false)

    fun clearActive() {
      store.remove(
        listOf(
          CACHE_FORCE_ENABLED,
          KEY_PREFERRED_LIBRARY_ID,
          KEY_PREFERRED_LIBRARY_NAME,
          KEY_PREFERRED_LIBRARY_TYPE,
        ),
      )
    }

    private fun getPreferredLibraryName(): String? = store.getString(KEY_PREFERRED_LIBRARY_NAME)

    fun getPreferredLibraryType(): LibraryType =
      store
        .getString(KEY_PREFERRED_LIBRARY_TYPE)
        ?.let { runCatching { LibraryType.valueOf(it) }.getOrNull() }
        ?: LibraryType.LIBRARY

    companion object {
      private const val CACHE_FORCE_ENABLED = "cache_force_enabled"
      private const val KEY_PREFERRED_LIBRARY_ID = "preferred_library_id"
      private const val KEY_PREFERRED_LIBRARY_NAME = "preferred_library_name"
      private const val KEY_PREFERRED_LIBRARY_TYPE = "preferred_library_type"
      private const val KEY_PREFERRED_LIBRARY_ORDERING = "preferred_library_ordering"
      private const val KEY_HIDE_COMPLETED = "hide_completed"
      private const val KEY_LIBRARY_GRID_SETTINGS = "library_grid_settings"
      private const val KEY_LEGACY_LIBRARY_GROUPING = "library_grouping"
      private const val KEY_LIBRARY_GROUPINGS = "library_groupings"
      private const val KEY_EPISODE_ORDERING = "episode_ordering"

      private val episodeOrderingEntryAdapter = moshi.adapter(EpisodeOrderingConfiguration::class.java)
      private val gridSettingsAdapter = moshi.adapter(LibraryGridSettings::class.java)
      private val libraryGroupingAdapter = moshi.adapter(LibraryGrouping::class.java)
    }
  }
