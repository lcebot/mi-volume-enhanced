package io.github.lcebot.mivolumeenhanced.hook.core

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Chain
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Executable

/*
 * Thin wrappers over the libxposed hook builder. Exceptions thrown by a hooker are handled by the
 * framework (module.prop sets exceptionMode=protective): the original call still runs.
 *
 * Every hook gets an id. An id belongs to one method: installing again with the same id on it replaces
 * the hook instead of stacking a second one, which matters when an installation that failed half way
 * is tried again. A plugin reloaded into a new class loader brings methods of its own.
 */

private const val ID_PREFIX = "mve:"

fun XposedInterface.after(target: Executable, id: String, action: (Chain, Any?) -> Unit): HookHandle =
    hook(target).setId(ID_PREFIX + id).intercept { chain ->
        val result = chain.proceed()
        action(chain, result)
        result
    }

fun XposedInterface.before(target: Executable, id: String, action: (Chain) -> Unit): HookHandle =
    hook(target).setId(ID_PREFIX + id).intercept { chain ->
        action(chain)
        chain.proceed()
    }

fun XposedInterface.around(target: Executable, id: String, hooker: (Chain) -> Any?): HookHandle =
    hook(target).setId(ID_PREFIX + id).intercept { chain -> hooker(chain) }

fun Chain.boolArg(index: Int): Boolean = getArg(index) == true
