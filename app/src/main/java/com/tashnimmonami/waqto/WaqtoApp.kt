package com.tashnimmonami.waqto

import android.app.Application
import android.content.Context
import android.os.StrictMode
import androidx.room.Room
import com.tashnimmonami.waqto.core.AppCatalog
import com.tashnimmonami.waqto.data.SettingsStore
import com.tashnimmonami.waqto.data.UsageDatabase
import com.tashnimmonami.waqto.data.UsageRepository
import com.tashnimmonami.waqto.domain.TrackingState
import com.tashnimmonami.waqto.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

class WaqtoApp : Application() {
    val graph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskWrites().detectNetwork().penaltyLog().build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().penaltyLog().build(),
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        graph.catalog.trim(level)
    }
}

class AppGraph(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val problem = MutableStateFlow<String?>(null)
    val state = MutableStateFlow(TrackingState())
    val settings = SettingsStore(context, scope) { problem.value = it }
    val catalog = AppCatalog(context)
    val updater by lazy { Updater(context, scope) }
    val repository = UsageRepository(
        Room.databaseBuilder(context, UsageDatabase::class.java, "usage.db").build(),
    )
}

val Context.waqto: AppGraph
    get() = (applicationContext as WaqtoApp).graph
