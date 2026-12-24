package com.craftforge.app

import android.app.Application
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.StockValues

class CraftForgeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StockValues.default = StockValues.open(this)
        RootManager.beforeWrite = { path, current -> StockValues.default?.remember(path, current) }
    }
}
