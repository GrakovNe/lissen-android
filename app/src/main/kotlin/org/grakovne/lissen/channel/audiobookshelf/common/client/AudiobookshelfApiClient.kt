package org.grakovne.lissen.channel.audiobookshelf.common.client

import okhttp3.ResponseBody
import org.grakovne.lissen.channel.audiobookshelf.common.api.Cacheable
import org.grakovne.lissen.channel.audiobookshelf.common.model.CurrentTimeProgressRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.FinishedProgressRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.MediaProgressResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.bookmark.BookmarkRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.bookmark.BookmarksItemResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.bookmark.BookmarksResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.connection.ServerStatusResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.metadata.AuthorItemsResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.metadata.LibrariesResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.metadata.LibraryResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.LocalSessionSyncRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.LocalSessionSyncResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.PlaybackSessionResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.PlaybackStartRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.ProgressSyncRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.playlist.LibraryPlaylistsResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.CredentialsLoginRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.LoggedUserResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.PersonalizedFeedResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.UserStateResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.BookResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibraryAuthorsResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibraryItemsBatchRequest
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibraryItemsBatchResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibraryItemsResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibraryNarratorsResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibrarySearchResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.LibraryStatsResponse
import org.grakovne.lissen.channel.audiobookshelf.podcast.model.PodcastItemsResponse
import org.grakovne.lissen.channel.audiobookshelf.podcast.model.PodcastResponse
import org.grakovne.lissen.channel.audiobookshelf.podcast.model.PodcastSearchResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Tag

interface AudiobookshelfApiClient {
  @GET("api/libraries")
  suspend fun fetchLibraries(
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibrariesResponse>

  @GET("api/libraries/{libraryId}")
  suspend fun fetchLibrary(
    @Path("libraryId") libraryId: String,
    @Query("include") include: String = "filterdata",
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibraryResponse>

  @GET("api/libraries/{libraryId}/personalized")
  suspend fun fetchPersonalizedFeed(
    @Path("libraryId") libraryId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<List<PersonalizedFeedResponse>>

  @GET("api/me/progress/{itemId}")
  suspend fun fetchLibraryItemProgress(
    @Path("itemId") itemId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<MediaProgressResponse>

  @PATCH("api/me/progress/{itemId}")
  suspend fun updateMediaProgress(
    @Path("itemId") itemId: String,
    @Body request: FinishedProgressRequest,
  ): Response<Unit>

  @PATCH("api/me/progress/{itemId}")
  suspend fun updateMediaProgressCurrentTime(
    @Path("itemId") itemId: String,
    @Body request: CurrentTimeProgressRequest,
  ): Response<Unit>

  @GET("status")
  suspend fun fetchServerStatus(): Response<ServerStatusResponse>

  @GET("api/me")
  suspend fun fetchUserState(
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<UserStateResponse>

  @GET("api/me/bookmarks/{libraryItemId}")
  suspend fun fetchBookmarksForItem(
    @Path("libraryItemId") libraryItemId: String,
  ): Response<BookmarksResponse>

  @POST("api/me/item/{libraryItemId}/bookmark")
  suspend fun createBookmarks(
    @Path("libraryItemId") libraryItemId: String,
    @Body request: BookmarkRequest,
  ): Response<BookmarksItemResponse>

  @DELETE("api/me/item/{libraryItemId}/bookmark/{totalTime}")
  suspend fun dropBookmarks(
    @Path("libraryItemId") libraryItemId: String,
    @Path("totalTime") totalTime: Int,
  ): Response<Unit>

  @GET("api/libraries/{libraryId}/items")
  suspend fun fetchLibraryItems(
    @Path("libraryId") libraryId: String,
    @Query("limit") pageSize: Int,
    @Query("page") pageNumber: Int,
    @Query("sort") sort: String,
    @Query("desc") desc: String,
    @Query("minified") minified: String = "1",
    @Query("filter") filter: String?,
    @Query("collapseseries") collapseSeries: String = "0",
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibraryItemsResponse>

  @GET("api/libraries/{libraryId}/items")
  suspend fun fetchPodcastItems(
    @Path("libraryId") libraryId: String,
    @Query("limit") pageSize: Int,
    @Query("page") pageNumber: Int,
    @Query("sort") sort: String,
    @Query("desc") desc: String,
    @Query("minified") minified: String = "1",
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<PodcastItemsResponse>

  @GET("api/libraries/{libraryId}/authors")
  suspend fun fetchLibraryAuthors(
    @Path("libraryId") libraryId: String,
    @Query("limit") limit: Int,
    @Query("page") page: Int,
    @Query("sort") sort: String,
    @Query("desc") desc: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibraryAuthorsResponse>

  @GET("api/libraries/{libraryId}/stats")
  suspend fun fetchLibraryStats(
    @Path("libraryId") libraryId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibraryStatsResponse>

  @GET("api/libraries/{libraryId}/narrators")
  suspend fun fetchLibraryNarrators(
    @Path("libraryId") libraryId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibraryNarratorsResponse>

  @GET("api/libraries/{libraryId}/playlists")
  suspend fun fetchLibraryPlaylists(
    @Path("libraryId") libraryId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<LibraryPlaylistsResponse>

  @GET("api/libraries/{libraryId}/search")
  suspend fun searchLibraryItems(
    @Path("libraryId") libraryId: String,
    @Query("q") request: String,
    @Query("limit") limit: Int,
  ): Response<LibrarySearchResponse>

  @GET("api/libraries/{libraryId}/search")
  suspend fun searchPodcasts(
    @Path("libraryId") libraryId: String,
    @Query("q") request: String,
    @Query("limit") limit: Int,
  ): Response<PodcastSearchResponse>

  @GET("api/items/{itemId}")
  suspend fun fetchLibraryItem(
    @Path("itemId") itemId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<BookResponse>

  @GET("api/items/{itemId}")
  suspend fun fetchPodcastEpisode(
    @Path("itemId") itemId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<PodcastResponse>

  @GET("api/authors/{authorId}?include=items")
  suspend fun fetchAuthorLibraryItems(
    @Path("authorId") authorId: String,
    @Tag cacheable: Cacheable = Cacheable(),
  ): Response<AuthorItemsResponse>

  @POST("api/items/batch/get")
  suspend fun fetchLibraryItemsBatch(
    @Body request: LibraryItemsBatchRequest,
  ): Response<LibraryItemsBatchResponse>

  @POST("api/session/{itemId}/sync")
  suspend fun publishLibraryItemProgress(
    @Path("itemId") itemId: String,
    @Body syncProgressRequest: ProgressSyncRequest,
  ): Response<Unit>

  @POST("api/session/local-all")
  suspend fun syncLocalSessions(
    @Body request: LocalSessionSyncRequest,
  ): Response<LocalSessionSyncResponse>

  @POST("api/items/{itemId}/play/{episodeId}")
  suspend fun startPodcastPlayback(
    @Path("itemId") itemId: String,
    @Path("episodeId") episodeId: String,
    @Body syncProgressRequest: PlaybackStartRequest,
  ): Response<PlaybackSessionResponse>

  @POST("api/items/{itemId}/play")
  suspend fun startLibraryPlayback(
    @Path("itemId") itemId: String,
    @Body syncProgressRequest: PlaybackStartRequest,
  ): Response<PlaybackSessionResponse>

  @POST("login")
  @Headers("x-return-tokens: true")
  suspend fun login(
    @Body request: CredentialsLoginRequest,
  ): Response<LoggedUserResponse>

  @POST("auth/refresh")
  @Headers("x-return-tokens: true")
  suspend fun refreshToken(
    @Header("x-refresh-token") refreshToken: String,
  ): Response<LoggedUserResponse>

  @GET("api/items/{itemId}/cover?raw=1")
  @Streaming
  suspend fun getItemCover(
    @Path("itemId") itemId: String,
  ): Response<ResponseBody>

  @GET("api/items/{itemId}/cover")
  @Streaming
  suspend fun getItemCover(
    @Path("itemId") itemId: String,
    @Query("width") width: Int?,
  ): Response<ResponseBody>

  @GET("api/authors/{authorId}/image")
  @Streaming
  suspend fun getAuthorImage(
    @Path("authorId") authorId: String,
    @Query("width") width: Int?,
  ): Response<ResponseBody>
}
