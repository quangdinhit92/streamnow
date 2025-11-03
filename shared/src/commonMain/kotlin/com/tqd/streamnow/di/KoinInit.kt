package com.tqd.streamnow.di

import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module


fun koinInit(vararg platformModule: Module) {
//    startKoin {
//        androidContext(this@MyApplication)
//        modules(sharedModule,* platformModule)
//    }
    stopKoin()
    // No-op for common code
}