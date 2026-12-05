package com.example.honortvnav

data class NavConfig(
    val name: String,
    val version: String,
    val notice: String,
    val categories: List<NavCategory>
)

data class NavCategory(
    val name: String,
    val items: List<NavItem>
)

data class NavItem(
    val title: String,
    val desc: String,
    val type: String, // "apk", "interface", "stream"
    val url: String
)
