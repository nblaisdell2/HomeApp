package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.local.JiraDao
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.remote.ApiException
import com.nblaisdell.home.data.remote.bodyOrThrow
import com.nblaisdell.home.data.remote.generated.api.JiraApi
import com.nblaisdell.home.data.sync.SyncCoordinator
import com.nblaisdell.home.data.sync.toEntity
import kotlinx.coroutines.flow.Flow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Jira projects and issues (HOME-90). The server reads them from Jira about every 15 minutes and
 * this device syncs its copy, so everything here works offline and the Jira token stays on the
 * server.
 */
@Singleton
class JiraRepository @Inject constructor(
    private val api: JiraApi,
    private val dao: JiraDao,
    private val sync: SyncCoordinator,
) {
    /** Null until the first sync. */
    val status: Flow<JiraStatusEntity?> = dao.observeStatus()

    val projectCount: Flow<Int> = dao.observeProjectCount()

    /**
     * Asks the server to read Jira now, then syncs the result. False if the server couldn't be
     * reached; a problem between the server and Jira shows in [status] instead.
     */
    suspend fun refresh(): Boolean = try {
        dao.putStatus(api.refreshJira().bodyOrThrow().toEntity())
        sync.syncNow()
        true
    } catch (e: IOException) {
        false
    } catch (e: ApiException) {
        false
    }
}
