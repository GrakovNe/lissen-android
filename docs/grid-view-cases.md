# Grid view: behaviour cases (#573)

Exploration branch. UI-only demo lives in the debug source set
(`GridVariantsDemoActivity`, variants v1..v8, launch extras `variant`, `columns`,
and `group` to pre-open a group drill-down); no production code is touched. This
doc records the behaviour decisions the grid must respect, grounded in the current
list implementation.

## 1. Grouping (author, series, genre, narrator, playlist)

Today a group is a header row (cover stack, title, book count, chevron) with the
group's books rendered inline below it when expanded (`LibraryGroupComposable`);
books are fetched per group on expand/prefetch (`LibraryViewModel.fetchGroupBooks`,
semaphore-limited to 3 concurrent). The list mode stays as it is — it is well
understood and its expansion works.

Grid decision: **groups are tiles in the same uniform grid** (stack of up to three
covers + name + count), never full-width section rows. Tapping a group tile opens
the group: the grid switches to the group's books (drill-down), with a back chip
in the top bar; the system back button pops to the tiles. The screen is a grid of
squares at every level — the defining constraint of this feature.

Rejected alternatives:

- Full-width header rows with books spliced inline below them: with grouping on and
  nothing expanded, the default view degenerates into a list of rows — exactly what
  the list mode already does. Mid-list insertion also displaces scroll position and
  mixes group tiles and book cells in one flow.
- Nested inner grid inside a header: nested lazy grids fight over measurement and
  scrolling, and a non-lazy inner grid would compose every cover of a group at once
  (authors can have hundreds of books).

Group books keep today's fetch semantics (whole-list fetch, `fetchGroupBooks`); in
the grid they are fetched on tap into the drill view with a loading state, and the
drill view is composed lazily by the grid. The drill model is single-level by
design (like a folder), unlike the list's multi-expansion `Set`; several groups can
be "open" only in the sense that their fetched books stay cached.

Series behave identically to authors; inside a series drill the books keep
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
One addition: opening a group whose visible books are empty (stale group list after
a background sync marks all its books finished) shows a centred hint in the drill
view instead of an empty grid; the tile keeps its stale count until the group list
refreshes. Today's list renders an empty `Column` in that state.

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
2. **Prefetch timing.** Keep `prefetchDistance` in items but at least one screen of
   tiles: `max(PAGE_SIZE, C * ~5)`. At 6 columns a screen is ~30 tiles; with the
   current 20 the prefetch chain would lag the viewport and bottom rows would show
   holes while scrolling fast.
3. **Anchor.** With the drill-down design there is no splicing: the drill view is
   its own grid over a whole-list fetch, so the paging stream keeps a single index
   space and `getRefreshKey`/`closestPageToPosition` keep working untouched. If a
   future design splices non-paging items back into the main grid, remember that
   `PagingState.anchorPosition` lives in the raw stream space and the two index
   spaces must never be mixed.
4. **Group books are not paginated** (whole-list fetches), so the drill grid
   composes its cells lazily without any paging logic of its own.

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