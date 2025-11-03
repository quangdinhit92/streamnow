package com.tqd.streamnow

import android.app.Application
import com.tqd.streamnow.di.koinInit
import com.tqd.streamnow.di.platformMoudle
import com.tqd.streamnow.di.sharedModule
import org.koin.core.context.startKoin
import org.koin.android.ext.koin.androidContext
class MyApplication: Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin { androidContext(this@MyApplication)

            modules(sharedModule,platformMoudle)
        }

    }

}