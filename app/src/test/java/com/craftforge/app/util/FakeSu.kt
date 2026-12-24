package com.craftforge.app.util

import java.io.File

/** Створює виконуваний `su`, що поводиться як оболонка з uid 0, але без жодних прав. */
fun createFakeSu(dir: File, prelude: String = ""): String = File(dir, "su-${System.nanoTime()}").apply {
    writeText(
        listOf("#!/bin/bash", "id() { echo 0; }", "export -f id", prelude, "exec bash \"\$@\"").joinToString("\n")
    )
    setExecutable(true)
}.path
