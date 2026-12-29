package com.pynbbz.reachout

import android.app.Application
import android.content.Context
import com.pynbbz.reachout.data.BeeperSchemaAdapter
import com.pynbbz.reachout.data.CallLogAdapter
import com.pynbbz.reachout.data.ContactsAdapter
import com.pynbbz.reachout.data.LocalDataStore
import com.pynbbz.reachout.data.ReachOutRepository
import com.pynbbz.reachout.data.SmsAdapter

class AppContainer(appContext: Context) {
    val localDataStore = LocalDataStore(appContext)
    val beeperAdapter = BeeperSchemaAdapter(appContext)
    val contactsAdapter = ContactsAdapter(appContext)
    val callLogAdapter = CallLogAdapter(appContext)
    val smsAdapter = SmsAdapter(appContext)
    val repository = ReachOutRepository(
        localDataStore = localDataStore,
        beeperAdapter = beeperAdapter,
        contactsAdapter = contactsAdapter,
        callLogAdapter = callLogAdapter,
        smsAdapter = smsAdapter
    )
}

class ReachOutApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
    }

    companion object {
        fun containerFrom(context: Context): AppContainer {
            val app = context.applicationContext as? ReachOutApp
            return app?.container ?: AppContainer(context.applicationContext)
        }
    }
}
