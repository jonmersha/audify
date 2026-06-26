package com.besheger.book.reader

import android.app.Application
import android.util.Log

class ReaderApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.d("ReaderApplication", "onCreate called")
    }
}
