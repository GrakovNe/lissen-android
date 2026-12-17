# Grid view: behaviour cases (#573)

Exploration branch. UI-only demo lives in the debug source set
(`GridVariantsDemoActivity`, variants v1..v8, launch extras `variant` and `columns`);
no production code is touched. This doc records the behaviour decisions the grid
must respect, grounded in the current list implementation.

## 1. Grouping (author, series, genre, narrator, playlist)

Today a group is a header row (cover stack, title, book count, chevron) with the
group's books rendered inline below it when expanded (`LibraryGroupComposable`);
books are fetched per group on expand/prefetch (`LibraryViewModel.fetchGroupBooks`,
semaphore-limited to 3 concurrent). The list mode stays as it is — it is well
understood and its expansion works.

Grid decision: **groups are tiles in the same uniform grid** (stack of up to three
covers + name + count). Tapping a tile **expands it inline**: the group's books are
laid out as rows of squares right after the tile, in the same grid, and the tiles
below flow down; tapping again collapses (the rows disappear). Several groups may be
expanded at once, parity with the list's `expanded: Set`. While the group's books
are being fetched, a row of shimmer cells stands in for them; fetch semantics stay
as today (whole-list fetch on expand/prefetch, `LibraryViewModel.fetchGroupBooks`,
semaphore-limited).

Rejected alternatives:

- Full-width header rows with books inline below them: with grouping on and nothing
  expanded, the default view degenerates into a list of rows — which is exactly what
  the list mode already does well.
- Drill-down (tap replaces the grid with the group's books, back chip on top):
  prototyped and dropped; it hides the parent context and adds a navigation state the
  list does not have, while inline expansion keeps the tile and its books on one
  screen, like the list users already know.
- Nested inner grid inside a header: nested lazy grids fight over measurement and
  scrolling, and a non-lazy inner grid would compose every cover of a group at once
  (authors can have hundreds of books).

Series behave identically to authors; inside a series expansion the books keep
`sortedBySeriesPosition` ordering.

## 2. Hide completed ("listened books can be revealed")

Current facts:

- The toggle is enabled only when `grouping == NONE` or force-cache
  (`HIDE_COMPLETED_GROUPINGS`, `QuickSettingsComposable`).
- Server mode with grouping: group list endpoints (`fetchLibraryAuthors`, stats,
  narrators) take no filter and `fetchAuthorBooks`/`fetchSeriesItems` do not apply
  it, so finished books stay everywhere and the toggle is disabled.
- Local cache mode: `CachedBookRepository` applies the hide-completed clauses to
  group list queries (`buildNameGroupPageQuery`/`CountQuery`), group items
  (`fetchNameGroupItems`) and series items (`fetchSeriesItems`). Finished books
  disappear from the expansion, counts shrink, and an author whose books are all
  finished leaves the group list entirely (GROUP BY over the filtered set).

Grid inherits both modes unchanged — the grid does not alter data semantics.
A group whose books are all finished and hidden loses its tile entirely (the local
cache's group queries filter the same way); toggling the filter while groups are
expanded resets the expansions, parity with today's `resetGroupExpansion`. If a
background sync empties an already-open group, its expansion renders an inline hint
row instead of silence; today's list renders an empty `Column` there.

If hide-completed is ever enabled for server grouping, it would need the filter on
group item fetches plus client-side dropping of zero-visible groups; group headers
come from unfiltered endpoints, so their counts would lie — hence the toggle stays
disabled there.

## 3. Pagination and anchor

Current facts: `PAGE_SIZE = 20`, `prefetchDistance = 20`, `initialLoadSize = 20`
(`LibraryViewModel.pageConfig`); `LibraryDefaultPagingSource.getRefreshKey` uses
`PagingState.anchorPosition` (index of the first visible item).

Grid-specific problems and decisions:

1. **Page boundary splitting a row.** 20 items over C columns leaves a partial row
   until the next page lands (visible hole, then a jump when it fills).
   Decision: round the requested page size up to a multiple of the column count —
   `fetchLibrary` accepts `pageSize`, so send `ceil(loadSize / C) * C`. Every page
   except the last then ends on a row boundary.
2. **Prefetch timing.** Trigger on the **last visible** item index, not the first:
   at the bottom of a list `firstVisibleItemIndex` stays around `size - itemsPerViewport`
   and never approaches the end, so a first-visible-based condition silently never
   fires. Gate on `firstVisibleIndex > 0` so the initial page cannot self-trigger, and
   fetch the next page when `lastVisibleIndex >= renderedCount - PREFETCH_ROWS`
   (≈ one screen of tiles ahead). Keep the server page size rounded to a multiple of
   the column count (point 1) so appended pages land on row boundaries.
3. **Anchor.** Group books spliced into the grid exist only in the rendered list, so
   the two index spaces (raw paging stream vs rendered rows) must never be mixed:
   `getRefreshKey`/`closestPageToPosition` operate on raw indices, UI scroll helpers
   and position restore on rendered ones, restoring by item key rather than index.
   Insertions happen below the first visible item when a user expands a visible tile,
   so the viewport top does not jump; the cases that do shift it (restore after
   rotation, filter toggles) go through the key-based restore.
4. **Group books are not paginated** (whole-list fetches), so the grid composes the
   spliced cells lazily without any paging logic of their own.

## 4. Search

Current facts: server search merges title and author matches
(`LibraryAudiobookshelfChannel.searchBooks`, byTitle/byAuthor in parallel); local
search is SQL over the cache; results are flat `BookEntry` — grouping is not applied
during search.

Grid decision:

- A search cell carries the same metadata rule as the list row
  (`BookMetadataComposable`): title up to 2 lines, author up to 1 line (hidden when
  grouping is AUTHOR), series up to 1 line (hidden when grouping is SERIES).
  An author query therefore shows the author under the cover — the user can tell
  which book matched their query.
- "Covers only" (the kids mode from V2) is an explicit view mode and is disabled
  while `searchRequested`: search results always use the metadata cell.
- Search stays flat: no group headers during search, parity with today.

## 5. Columns, spans, a11y

- Columns 2..6 from settings (the issue asks for adjustable per row);
  `GridCells.Adaptive` (min cover ~120.dp) for landscape and tablets.
- Recent-books block and section headers stay `maxLineSpan` items.
- Cells expose title (and author when shown) through merged semantics, like list rows.

## Demo

Debug activity `GridVariantsDemoActivity` (variants v1..v8; launch extras `variant`,
`columns`). v7 is the behaviour scenario: group tiles with inline expansion, a
"скрыть завершённые" toggle chip and a "в конец списка" chip that reproduces
"the user scrolled to the end" deterministically for screenshots. The scenario
sequence (4 columns): collapsed tiles → one series expanded → two expanded →
at the end with the next page loading → page 2 appended with expansions intact →
hide-completed applied (all-finished group's tile gone, counts pruned).