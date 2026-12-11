package ru.pyxiion.ignis.api.wrapper

import ru.pyxiion.ignis.api.ConnectGate
import ru.pyxiion.ignis.api.ConnectGates
import ru.pyxiion.ignis.api.MetaTableRegistry
import ru.pyxiion.ignis.api.util.metaTable
import ru.pyxiion.ignis.unwrap
import ru.pyxiion.ignis.wrapObject
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue

/** A client that is still in configuration: no player entity yet, so only identity, locale and `data` exist. */
object ConnectionWrap {

    fun wrap(gate: ConnectGate, data: LuaTable): LuaTable {
        val t = wrapObject(MetaTableRegistry.CONNECTION, "connection", gate)
        t.rawset("data", data)
        return t
    }

    private val BUILT by lazy { metaTable<ConnectGate> {
        prop("uuid") { LuaValue.valueOf(uuid.toString()) }
        prop("name") { LuaValue.valueOf(name) }
        prop("locale") { LuaValue.valueOf(locale) }
        propWithTable("data") { self -> self.rawget("data") }

        method("kick") { args ->
            val gate = args.arg(1).checktable().unwrap<ConnectGate>()
            ConnectGates.kick(gate, args.arg(2).optjstring("Kicked"))
            LuaValue.NIL
        }

        toString { "[connection $name]" }
    }}

    fun initMeta(meta: LuaTable) {
        BUILT.apply(meta)
    }
}
