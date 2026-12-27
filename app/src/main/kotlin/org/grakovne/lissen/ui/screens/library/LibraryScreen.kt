package org.grakovne.lissen.ui.screens.library

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import coil3.ImageLoader
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.grakovne.lissen.R
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.common.withHaptic
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.LibraryViewType
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.domain.groupId
import org.grakovne.lissen.ui.components.withScrollbar
import org.grakovne.lissen.ui.extensions.withMinimumTime
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.ui.screens.common.RequestLocalNetworkPermission
import org.grakovne.lissen.ui.screens.common.RequestNotificationPermissions
import org.grakovne.lissen.ui.screens.library.composables.AuthorComposable
import org.grakovne.lissen.ui.screens.library.composables.BookComposable
import org.grakovne.lissen.ui.screens.library.composables.DefaultActionComposable
import org.grakovne.lissen.ui.screens.library.composables.ExpandingPlayerSheet
import org.grakovne.lissen.ui.screens.library.composables.GenreComposable
import org.grakovne.lissen.ui.screens.library.composables.GridExpansion
import org.grakovne.lissen.ui.screens.library.composables.LibraryGridSpacing
import org.grakovne.lissen.ui.screens.library.composables.LibrarySearchActionComposable
import org.grakovne.lissen.ui.screens.library.composables.LibrarySwitchComposable
import org.grakovne.lissen.ui.screens.library.composables.MiniPlayerComposable
import org.grakovne.lissen.ui.screens.library.composables.NarratorComposable
import org.grakovne.lissen.ui.screens.library.composables.PlaylistComposable
import org.grakovne.lissen.ui.screens.library.composables.QuickSettingsComposable
import org.grakovne.lissen.ui.screens.library.composables.RecentBooksComposable
import org.grakovne.lissen.ui.screens.library.composables.SeriesComposable
import org.grakovne.lissen.ui.screens.library.composables.expandedGroup
import org.grakovne.lissen.ui.screens.library.composables.fallback.LibraryFallbackComposable
import org.grakovne.lissen.ui.screens.library.composables.gridExpansion
import org.grakovne.lissen.ui.screens.library.composables.keepTileInPlace
import org.grakovne.lissen.ui.screens.library.composables.libraryGridColumns
import org.grakovne.lissen.ui.screens.library.composables.placeholder.LibraryGridItemPlaceholderComposable
import org.grakovne.lissen.ui.screens.library.composables.placeholder.LibraryPlaceholderComposable
import org.grakovne.lissen.ui.screens.library.composables.placeholder.RecentBooksPlaceholderComposable
import org.grakovne.lissen.ui.screens.library.composables.rememberGroupRevealState
import org.grakovne.lissen.ui.screens.library.composables.rememberMiniPlayerExpansionState
import org.grakovne.lissen.ui.screens.library.composables.scrollBackToGroup
import org.grakovne.lissen.viewmodel.CachingModelView
import org.grakovne.lissen.viewmodel.LibrarySettingsViewModel
import org.grakovne.lissen.viewmodel.LibraryViewModel
import org.grakovne.lissen.viewmodel.PlaybackSettingsViewModel
import org.grakovne.lissen.viewmodel.PlayerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
  navController: AppNavigationService,
  libraryViewModel: LibraryViewModel = hiltViewModel(),
  playerViewModel: PlayerViewModel = hiltViewModel(),
  settingsViewModel: LibrarySettingsViewModel = hiltViewModel(),
  cachingModelView: CachingModelView = hiltViewModel(),
  imageLoader: ImageLoader,
  networkService: NetworkService,
  linkedSearchToken: String? = null,
) {
  val view: View = LocalView.current
  val coroutineScope = rememberCoroutineScope()
  val expansionState = rememberMiniPlayerExpansionState()
  val playbackSettingsViewModel: PlaybackSettingsViewModel = hiltViewModel()
  val seekTime by playbackSettingsViewModel.seekTime.collectAsState()

  val activity = LocalActivity.current
  val recentBooks: List<RecentBook> by libraryViewModel.recentBooks.collectAsState()

  var currentLibraryId by rememberSaveable { mutableStateOf("") }
  var localCacheUpdatedAt by rememberSaveable { mutableLongStateOf(0L) }
  var currentOrdering by rememberSaveable(stateSaver = LibraryOrderingConfiguration.saver) {
    mutableStateOf(LibraryOrderingConfiguration.default)
  }
  var pullRefreshing by remember { mutableStateOf(false) }
  // the content stays on screen, and with it the scroll position
  var silentRefreshing by remember { mutableStateOf(false) }
  val recentBookRefreshing by libraryViewModel.recentBookUpdating.collectAsState()
  val searchRequested by libraryViewModel.searchRequested.collectAsState()
  val searchToken by libraryViewModel.searchToken.collectAsState()
  val preparingError by playerViewModel.preparingError.collectAsState()

  val preferredLibrary by settingsViewModel.preferredLibrary.collectAsState()
  val libraries by settingsViewModel.libraries.collectAsState()

  var preferredLibraryExpanded by remember { mutableStateOf(false) }
  var preferencesExpanded by remember { mutableStateOf(false) }

  val library = libraryViewModel.getPager(searchRequested).collectAsLazyPagingItems()
  val libraryCount by libraryViewModel.totalCount.collectAsState()
  val groups by libraryViewModel.groups.collectAsState()
  val libraryGrouping by settingsViewModel.libraryGrouping.collectAsState(LibraryGrouping.NONE)

  val libraryListState = rememberLazyGridState()

  val viewSettings by settingsViewModel.libraryViewSettings.collectAsState()
  val gridEnabled = viewSettings.type == LibraryViewType.GRID
  val groupReveal = rememberGroupRevealState()
  val columns = if (gridEnabled) libraryGridColumns() else 1

  val expandedGroupId = groups.expanded.singleOrNull() ?: groupReveal.collapsingGroupId
  // One scan of the paging snapshot per change, instead of one per call site.
  val gridExpansion: GridExpansion? by
    remember(library, expandedGroupId, columns, gridEnabled) {
      derivedStateOf { library.gridExpansion(expandedGroupId, columns).takeIf { gridEnabled } }
    }

  fun toggleGroup(
    entry: LibraryEntry,
    index: Int,
  ) {
    val groupId = entry.groupId() ?: return
    if (gridEnabled) {
      val wasExpanded = groupId in groups.expanded
      if (!wasExpanded) libraryListState.keepTileInPlace("library_item_$index", index, gridExpansion)
      groupReveal.onToggle(groupId, wasExpanded)
    }
    libraryViewModel.toggleGroup(entry, exclusive = gridEnabled)
  }

  fun resetGroupExpansion() {
    groupReveal.reset()
    libraryViewModel.resetGroupExpansion()
  }

  fun collapseGroups(animate: Boolean) {
    if (animate) groupReveal.collapse(groups.expanded.singleOrNull()) else groupReveal.reset()
    when {
      gridEnabled -> gridExpansion?.let { libraryListState.scrollBackToGroup(it) }

      // A list row may hold a whole series, so its offset cannot carry over to the grid.
      groups.expanded.isNotEmpty() -> libraryListState.requestScrollToItem(libraryListState.firstVisibleItemIndex)
    }
    libraryViewModel.collapseGroups()
  }

  BackHandler {
    when {
      expansionState.isActive -> expansionState.collapse()
      searchRequested && linkedSearchToken != null -> navController.goBack()
      searchRequested -> libraryViewModel.dismissSearch()
      gridEnabled && groups.expanded.isNotEmpty() -> collapseGroups(animate = true)
      else -> activity?.moveTaskToBack(true)
    }
  }

  fun refreshContent(showPullRefreshing: Boolean) {
    silentRefreshing = false
    coroutineScope.launch {
      if (libraryViewModel.hasCredentials().not()) {
        navController.showLogin()
        return@launch
      }

      if (showPullRefreshing) {
        pullRefreshing = true
      }

      val minimumTime =
        when (showPullRefreshing) {
          true -> 500L
          false -> 0L
        }

      withMinimumTime(minimumTime) {
        refreshLibraryContent(
          refreshPaging = library::refresh,
          fetchLibraries = settingsViewModel::fetchLibraries,
          fetchRecentListening = libraryViewModel::fetchRecentListening,
        )
      }

      pullRefreshing = false
    }
  }

  RequestNotificationPermissions()

  RequestLocalNetworkPermission(
    onGranted = { refreshContent(showPullRefreshing = false) },
  )

  val isPlaceholderRequired by remember(library) {
    derivedStateOf {
      if (searchRequested) {
        return@derivedStateOf false
      }

      pullRefreshing || (!silentRefreshing && (recentBookRefreshing || library.loadState.refresh is LoadState.Loading))
    }
  }

  LaunchedEffect(preparingError) {
    if (preparingError && cachingModelView.localCacheUsing().not()) {
      playerViewModel.clearPlayingBook()
    }
  }

  LaunchedEffect(Unit) {
    if (linkedSearchToken != null) {
      libraryViewModel.applyLinkedSearch(linkedSearchToken)
    }
  }

  val pullRefreshState = rememberPullToRefreshState()

  val titleTextStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
  val titleHeightDp = with(LocalDensity.current) { titleTextStyle.lineHeight.toPx().toDp() }

  val playingBook by playerViewModel.book.collectAsState()
  val context = LocalContext.current

  LaunchedEffect(playingBook?.id) {
    if (playingBook == null) expansionState.collapse()
  }

  fun isRecentVisible(): Boolean {
    val fetchAvailable = networkService.isNetworkAvailable() || cachingModelView.localCacheUsing()
    val hasContent = recentBooks.isEmpty().not()

    return searchRequested.not() && hasContent && fetchAvailable
  }

  LaunchedEffect(Unit) {
    playerViewModel.updatePlayingItem()

    val emptyContent = library.itemCount == 0
    val libraryChanged = currentLibraryId != settingsViewModel.fetchPreferredLibraryId()
    val orderingChanged = currentOrdering != settingsViewModel.fetchLibraryOrdering()

    val localCacheUsing = cachingModelView.localCacheUsing()
    val localCacheUpdated = cachingModelView.fetchLatestUpdate(currentLibraryId)?.let { it > localCacheUpdatedAt } ?: true

    if (libraryChanged) {
      resetGroupExpansion()
    }

    if (emptyContent || libraryChanged || orderingChanged || (localCacheUsing && localCacheUpdated)) {
      currentLibraryId = settingsViewModel.fetchPreferredLibraryId()
      currentOrdering = settingsViewModel.fetchLibraryOrdering()
      localCacheUpdatedAt = cachingModelView.fetchLatestUpdate(currentLibraryId) ?: 0L
      silentRefreshing = false

      refreshLibraryContent(
        refreshPaging = library::refresh,
        fetchLibraries = settingsViewModel::fetchLibraries,
        fetchRecentListening = libraryViewModel::fetchRecentListening,
      )
    } else {
      settingsViewModel.fetchLibraries()
    }

    if (libraryViewModel.hasCredentials().not()) {
      navController.showLogin()
    }
  }

  LaunchedEffect(library, searchRequested) {
    if (searchRequested) return@LaunchedEffect

    libraryViewModel.finishedChanges.collect {
      libraryViewModel.refreshOnFinishedChange {
        silentRefreshing = library.itemCount > 0
        library.refresh()
      }
    }
  }

  fun provideLibraryTitle(): String {
    val type = libraryViewModel.fetchPreferredLibraryType()

    return when (type) {
      LibraryType.LIBRARY -> {
        libraryViewModel
          .fetchPreferredLibraryTitle()
          ?: context.getString(R.string.library_screen_library_title)
      }

      LibraryType.PODCAST -> {
        libraryViewModel
          .fetchPreferredLibraryTitle()
          ?: context.getString(R.string.library_screen_podcast_title)
      }
    }
  }

  val libraryTitle = remember(preferredLibrary) { provideLibraryTitle() }
  val recentVisible by remember { derivedStateOf { isRecentVisible() } }

  val navBarTitle by remember(libraryTitle) {
    derivedStateOf {
      val recentBlockVisible =
        libraryListState.layoutInfo.visibleItemsInfo
          .firstOrNull()
          ?.key == "recent_books"

      when {
        isPlaceholderRequired -> context.getString(R.string.library_screen_continue_listening_title)
        recentVisible && recentBlockVisible -> context.getString(R.string.library_screen_continue_listening_title)
        else -> libraryTitle
      }
    }
  }

  Scaffold(
    topBar = {
      TopAppBar(
        actions = {
          AnimatedContent(
            targetState = searchRequested,
            label = "library_action_animation",
            transitionSpec = {
              fadeIn(animationSpec = keyframes { durationMillis = 150 }) togetherWith
                fadeOut(animationSpec = keyframes { durationMillis = 150 })
            },
          ) { isSearchRequested ->
            when (isSearchRequested) {
              true -> {
                LibrarySearchActionComposable(
                  currentSearchToken = searchToken,
                  autoFocus = linkedSearchToken == null,
                  onSearchDismissed = {
                    when (linkedSearchToken) {
                      null -> libraryViewModel.dismissSearch()
                      else -> navController.goBack()
                    }
                  },
                  onSearchRequested = { libraryViewModel.updateSearch(it) },
                )
              }

              false -> {
                DefaultActionComposable(
                  onSearchRequested = { libraryViewModel.requestSearch() },
                  onPreferencesRequested = { preferencesExpanded = true },
                )
              }
            }
          }
        },
        title = {
          if (!searchRequested) {
            Row(
              modifier =
                when (navBarTitle) {
                  libraryTitle -> {
                    Modifier
                      .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                      ) { preferredLibraryExpanded = true }
                      .fillMaxWidth()
                  }

                  else -> {
                    Modifier.fillMaxWidth()
                  }
                },
            ) {
              Text(
                text = navBarTitle,
                style = titleTextStyle,
                maxLines = 1,
                modifier =
                  Modifier
                    .testTag("libraryNavBarTitle")
                    .semantics { heading() },
              )

              if (navBarTitle == libraryTitle) {
                LibrarySwitchComposable { preferredLibraryExpanded = true }
              }
            }
          }
        },
        modifier = Modifier.systemBarsPadding(),
      )
    },
    bottomBar = {
      if (!expansionState.isActive) {
        playingBook?.let {
          Surface(shadowElevation = 4.dp) {
            MiniPlayerComposable(
              navController = navController,
              book = it,
              imageLoader = imageLoader,
              playerViewModel = playerViewModel,
              libraryType = it.libraryType ?: preferredLibrary?.type,
              expansionState = expansionState,
            )
          }
        }
      }
    },
    modifier =
      Modifier
        .testTag("libraryScreen")
        .systemBarsPadding()
        .fillMaxSize(),
    content = { innerPadding ->
      Box(
        modifier =
          Modifier
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding)
            .pullToRefresh(
              isRefreshing = pullRefreshing,
              state = pullRefreshState,
              onRefresh = { withHaptic(view) { refreshContent(showPullRefreshing = true) } },
            ).fillMaxSize(),
      ) {
        val showScrollbar by remember {
          derivedStateOf {
            val scrolledDown = libraryListState.firstVisibleItemIndex > 0 || libraryListState.firstVisibleItemScrollOffset > 0
            libraryListState.isScrollInProgress && scrolledDown
          }
        }

        val scrollbarAlpha by animateFloatAsState(
          targetValue = if (showScrollbar) 1f else 0f,
          animationSpec = tween(durationMillis = 300),
        )

        LazyVerticalGrid(
          columns = GridCells.Fixed(columns),
          state = libraryListState,
          modifier =
            Modifier
              .testTag("libraryGrid")
              .fillMaxSize()
              .imePadding()
              .withScrollbar(
                state = libraryListState,
                color = colorScheme.onBackground.copy(alpha = scrollbarAlpha),
                totalItems = libraryCount,
                ignoreItems = listOf("recent_books", "library_title"),
              ),
          contentPadding = PaddingValues(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(LibraryGridSpacing),
        ) {
          item(key = "recent_books", span = { GridItemSpan(maxLineSpan) }) {
            val showRecent = recentVisible

            Column(modifier = Modifier.fillMaxWidth()) {
              when {
                isPlaceholderRequired -> {
                  RecentBooksPlaceholderComposable(
                    libraryViewModel = libraryViewModel,
                  )

                  Spacer(modifier = Modifier.height(RECENT_SECTION_SPACING))
                }

                showRecent -> {
                  RecentBooksComposable(
                    navController = navController,
                    recentBooks = recentBooks,
                    imageLoader = imageLoader,
                    libraryViewModel = libraryViewModel,
                  )

                  Spacer(modifier = Modifier.height(RECENT_SECTION_SPACING))
                }
              }
            }
          }

          item(key = "library_title", span = { GridItemSpan(maxLineSpan) }) {
            Column(modifier = Modifier.fillMaxWidth()) {
              if (!searchRequested && recentVisible && isPlaceholderRequired.not()) {
                AnimatedContent(
                  targetState = navBarTitle,
                  transitionSpec = {
                    fadeIn(
                      animationSpec =
                        tween(300),
                    ) togetherWith
                      fadeOut(
                        animationSpec =
                          tween(
                            300,
                          ),
                      )
                  },
                  label = "library_header_fade",
                ) {
                  when {
                    it == libraryTitle -> {
                      Spacer(
                        modifier =
                          Modifier
                            .fillMaxWidth()
                            .height(titleHeightDp),
                      )
                    }

                    else -> {
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                          Modifier
                            .clickable(
                              interactionSource = remember { MutableInteractionSource() },
                              indication = null,
                            ) { preferredLibraryExpanded = true }
                            .fillMaxWidth(),
                      ) {
                        Text(
                          style = titleTextStyle,
                          text = libraryTitle,
                        )

                        LibrarySwitchComposable { preferredLibraryExpanded = true }
                      }
                    }
                  }
                }
              }

              Spacer(modifier = Modifier.height(6.dp))
            }
          }

          when {
            isPlaceholderRequired && gridEnabled -> {
              items(columns * 5) { LibraryGridItemPlaceholderComposable() }
            }

            isPlaceholderRequired -> {
              item(span = { GridItemSpan(maxLineSpan) }) { LibraryPlaceholderComposable() }
            }

            library.itemCount == 0 -> {
              item(span = { GridItemSpan(maxLineSpan) }) {
                LibraryFallbackComposable(
                  searchRequested = searchRequested,
                  grouping = libraryGrouping,
                  contentCachingModelView = cachingModelView,
                  networkService = networkService,
                  libraryViewModel = libraryViewModel,
                )
              }
            }

            else -> {
              val expansion = gridExpansion

              fun libraryEntries(
                from: Int,
                until: Int,
              ) = items(count = until - from, key = { "library_item_${from + it}" }) { offset ->
                val index = from + offset
                when (val entry = library[index] ?: return@items) {
                  is LibraryEntry.BookEntry -> {
                    BookComposable(
                      book = entry.book,
                      imageLoader = imageLoader,
                      navController = navController,
                      grouping = libraryGrouping,
                      viewSettings = viewSettings,
                    )
                  }

                  is LibraryEntry.SeriesEntry -> {
                    SeriesComposable(
                      series = entry,
                      expanded = entry.id in groups.expanded,
                      loading = entry.id in groups.loading,
                      books = groups.books[entry.id].orEmpty(),
                      imageLoader = imageLoader,
                      navController = navController,
                      onToggle = { toggleGroup(entry, index) },
                      viewSettings = viewSettings,
                      onPrefetch = { libraryViewModel.prefetchGroup(entry) },
                    )
                  }

                  is LibraryEntry.AuthorEntry -> {
                    AuthorComposable(
                      author = entry,
                      expanded = entry.id in groups.expanded,
                      loading = entry.id in groups.loading,
                      books = groups.books[entry.id].orEmpty(),
                      imageLoader = imageLoader,
                      navController = navController,
                      onToggle = { toggleGroup(entry, index) },
                      viewSettings = viewSettings,
                      onPrefetch = { libraryViewModel.prefetchGroup(entry) },
                    )
                  }

                  is LibraryEntry.GenreEntry -> {
                    GenreComposable(
                      genre = entry,
                      expanded = entry.id in groups.expanded,
                      loading = entry.id in groups.loading,
                      books = groups.books[entry.id].orEmpty(),
                      imageLoader = imageLoader,
                      navController = navController,
                      onToggle = { toggleGroup(entry, index) },
                      viewSettings = viewSettings,
                    )
                  }

                  is LibraryEntry.NarratorEntry -> {
                    NarratorComposable(
                      narrator = entry,
                      expanded = entry.id in groups.expanded,
                      loading = entry.id in groups.loading,
                      books = groups.books[entry.id].orEmpty(),
                      imageLoader = imageLoader,
                      navController = navController,
                      onToggle = { toggleGroup(entry, index) },
                      viewSettings = viewSettings,
                    )
                  }

                  is LibraryEntry.PlaylistEntry -> {
                    PlaylistComposable(
                      playlist = entry,
                      expanded = entry.id in groups.expanded,
                      imageLoader = imageLoader,
                      navController = navController,
                      onToggle = { toggleGroup(entry, index) },
                      viewSettings = viewSettings,
                    )
                  }
                }
              }

              libraryEntries(0, expansion?.rowEnd ?: library.itemCount)

              expansion?.let {
                expandedGroup(
                  expansion = it,
                  columns = columns,
                  groups = groups,
                  state = libraryListState,
                  reveal = groupReveal,
                  imageLoader = imageLoader,
                  navController = navController,
                  onCollapse = { toggleGroup(it.group, it.index) },
                )
                libraryEntries(it.rowEnd, library.itemCount)
              }
            }
          }
        }

        if (!searchRequested) {
          PullToRefreshDefaults.Indicator(
            isRefreshing = pullRefreshing,
            state = pullRefreshState,
            containerColor = colorScheme.background,
            modifier = Modifier.align(Alignment.TopCenter),
          )
        }
      }
    },
  )

  if (expansionState.isActive) {
    playingBook?.let { book ->
      ExpandingPlayerSheet(
        expansionState = expansionState,
        book = book,
        imageLoader = imageLoader,
        playerViewModel = playerViewModel,
        cachingModelView = cachingModelView,
        navController = navController,
        libraryType = book.libraryType ?: preferredLibrary?.type ?: LibraryType.LIBRARY,
        seekTime = seekTime,
      )
    }
  }

  if (preferredLibraryExpanded) {
    PreferredLibrarySettingComposable(
      libraries = libraries,
      preferredLibrary = preferredLibrary,
      onDismissRequest = { preferredLibraryExpanded = false },
      onItemSelected = {
        settingsViewModel.preferLibrary(it)
        currentLibraryId = settingsViewModel.fetchPreferredLibraryId()
        resetGroupExpansion()
        refreshContent(false)

        playerViewModel.updatePlayingItem()
        preferredLibraryExpanded = false
      },
    )
  }

  if (preferencesExpanded) {
    QuickSettingsComposable(
      cachingModelView = cachingModelView,
      librarySettingsViewModel = settingsViewModel,
      libraryViewModel = libraryViewModel,
      navController = navController,
      onDismissRequest = { preferencesExpanded = false },
      onForceLocalToggled = {
        cachingModelView.toggleCacheForce()
        playerViewModel.book.value?.let { book ->
          val representationMismatch = cachingModelView.localCacheUsing() != book.localProvided
          if (representationMismatch || playerViewModel.isPlaybackReady.value.not()) {
            playerViewModel.preparePlayback(book.id, book.libraryType)
          }
        }
        resetGroupExpansion()
        refreshContent(showPullRefreshing = false)
        coroutineScope.launch { libraryListState.scrollToItem(0) }
      },
      onHideCompletedToggled = {
        settingsViewModel.toggleHideCompleted()
        resetGroupExpansion()
        refreshContent(showPullRefreshing = false)
        coroutineScope.launch { libraryListState.scrollToItem(0) }
      },
      onViewSettingsChanged = { settings ->
        if (settings != viewSettings) collapseGroups(animate = false)
        settingsViewModel.preferLibraryViewSettings(settings)
      },
      onGroupingSelected = { grouping ->
        settingsViewModel.preferLibraryGrouping(grouping)
        resetGroupExpansion()
        refreshContent(showPullRefreshing = false)
        coroutineScope.launch { libraryListState.scrollToItem(0) }
      },
      onSortingChanged = {
        refreshContent(showPullRefreshing = false)
        coroutineScope.launch { libraryListState.scrollToItem(0) }
      },
    )
  }
}

internal suspend fun refreshLibraryContent(
  refreshPaging: () -> Unit,
  fetchLibraries: suspend () -> Unit,
  fetchRecentListening: suspend () -> Unit,
) = coroutineScope {
  refreshPaging()
  launch { fetchLibraries() }
  launch { fetchRecentListening() }
}

private val RECENT_SECTION_SPACING = 14.dp
