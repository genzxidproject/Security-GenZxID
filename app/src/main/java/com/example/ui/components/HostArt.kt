package com.example.ui.components

import com.example.data.model.HostMascot

internal val HostMascot.art: Pal
    get() = when (this) {
        HostMascot.SERVER -> Pal.Server
        HostMascot.HOUSE -> Pal.House
        HostMascot.CLOUD -> Pal.Cloud
        HostMascot.TERMINAL -> Pal.Terminal
        HostMascot.FOLDER -> Pal.Folder
        HostMascot.HERMES -> Pal.Hermes
        HostMascot.GUARD -> Pal.Guard
        HostMascot.GIFT -> Pal.Gift
        HostMascot.BOOK -> Pal.Book
    }
