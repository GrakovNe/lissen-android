package org.grakovne.lissen.content.cache.persistent

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import org.grakovne.lissen.domain.CacheStatus
import org.grakovne.lissen.domain.DetailedItem
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CachingSessionRegistry
  @Inject
  constructor() {
    private val jobs = mutableMapOf<String, Job>()
    private val statuses = LinkedHashMap<String, Pair<DetailedItem, CacheState>>()
    private val pending = mutableSetOf<String>()
    private var errorMarked = false

    // series downloads: which series each registered item was queued for, and which items still wait for their turn
    private val seriesOf = mutableMapOf<String, String>()
    private val queued = mutableSetOf<String>()

    private val _activeSeries = MutableStateFlow<Set<String>>(emptySet())
    val activeSeries: StateFlow<Set<String>> = _activeSeries.asStateFlow()

    fun register(
      itemId: String,
      job: Job,
      seriesId: String? = null,
    ) {
      jobs.remove(itemId)?.cancel()
      jobs[itemId] = job
      pending.add(itemId)

      queued.remove(itemId)
      seriesOf.remove(itemId)
      seriesId?.let {
        seriesOf[itemId] = it
        queued.add(itemId)
      }
      publishSeries()
    }

    fun isRegistered(itemId: String): Boolean = jobs.containsKey(itemId)

    fun markStarted(itemId: String) {
      queued.remove(itemId)
    }

    fun queuedItems(): Set<String> = queued.toSet()

    fun cancel(itemId: String): Boolean {
      pending.remove(itemId)
      statuses.remove(itemId)
      forget(itemId)

      val job = jobs.remove(itemId) ?: return false
      job.cancel()
      return true
    }

    /** Cancels every item queued for [seriesId] and returns their ids. */
    fun cancelSeries(seriesId: String): List<String> =
      seriesOf
        .filterValues { it == seriesId }
        .keys
        .toList()
        .onEach { cancel(it) }

    private fun forget(itemId: String) {
      queued.remove(itemId)
      seriesOf.remove(itemId)?.let { publishSeries() }
    }

    private fun publishSeries() {
      _activeSeries.value = seriesOf.values.toSet()
    }

    suspend fun cancelAll(): List<String> {
      val itemIds = (jobs.keys + statuses.keys + pending).toList()

      teardown().joinAll()

      return itemIds
    }

    fun drainAll(): List<String> {
      val inFlight =
        (
          pending +
            jobs.keys +
            statuses.filterValues { (_, state) -> state.status == CacheStatus.Caching }.keys
        ).toList()

      teardown()

      return inFlight
    }

    private fun teardown(): List<Job> {
      val cancelledJobs = jobs.values.toList()

      clear()

      cancelledJobs.forEach { it.cancel() }
      return cancelledJobs
    }

    fun markError() {
      errorMarked = true
    }

    fun settle(
      itemId: String,
      job: Job,
    ) {
      if (jobs[itemId] === job) {
        pending.remove(itemId)
        jobs.remove(itemId)
        forget(itemId)
      }
    }

    fun updateStatus(
      item: DetailedItem,
      state: CacheState,
    ) {
      pending.remove(item.id)
      statuses[item.id] = item to state
    }

    fun notificationItems(): List<Pair<DetailedItem, CacheState>> = statuses.values.toList()

    fun inProgress(): Boolean = pending.isNotEmpty() || statuses.values.any { (_, state) -> state.status == CacheStatus.Caching }

    fun hasErrors(): Boolean = errorMarked || statuses.values.any { (_, state) -> state.status == CacheStatus.Error }

    private fun clear() {
      pending.clear()
      statuses.clear()
      jobs.clear()
      queued.clear()
      seriesOf.clear()
      publishSeries()
      errorMarked = false
    }
  }
