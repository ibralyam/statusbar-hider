package io.github.ibralyam.sbhider

/** Engine-independent dispatch shared by the legacy and the modern entry points. */
internal object Core {

    fun onAppProcess(engine: Engine, pkg: String) {
        SbLog.attach(engine)
        AppProcessHooks.install(engine, pkg)
    }

    fun onSystemServer(engine: Engine, loader: ClassLoader) {
        SbLog.attach(engine)
        SystemServerHooks.install(engine, loader)
    }

    /** Runs inside the module's own process so the manager screen can show "active". */
    fun onSelf(engine: Engine, loader: ClassLoader) {
        SbLog.attach(engine)
        val cls = Reflect.classOrNull(loader, ModuleState::class.java.name) ?: return
        val hooked = engine.hookAll(cls, "isActive", before("ModuleState.isActive") { it.returnEarly(true) })
        val info = engine.hookAll(
            cls,
            "frameworkRaw",
            before("ModuleState.frameworkRaw") { it.returnEarly(engine.frameworkInfo().encode()) },
        )
        SbLog.i("self: engine=${engine.name} isActive hooked=$hooked frameworkRaw hooked=$info")
    }
}
