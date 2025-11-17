package com.tqd.streamnow.di


import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.tqd.streamnow.MainViewModel

import com.tqd.streamnow.ServerViewModel
import org.koin.core.module.dsl.viewModel


import org.koin.dsl.module



val platformMoudle = module {
        single<Moshi> {
                Moshi.Builder()
                        .add(KotlinJsonAdapterFactory())
                        .build()
        }
        viewModel {
                MainViewModel(get(), moshi = get () )
        }
        viewModel { ServerViewModel(get(),get()) }


}
