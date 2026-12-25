package dev.tachyonscript.playground;

import dev.tachyonscript.api.declaration.NativeDeclaration;
import dev.tachyonscript.api.natives.NativeFunction;
import dev.tachyonscript.api.registry.Bindings;
import dev.tachyonscript.api.storage.KeyedValues;
import dev.tachyonscript.api.type.ClassType;
import dev.tachyonscript.compiler.CompiledModule;
import dev.tachyonscript.ir.FunctionRef;
import dev.tachyonscript.ir.GlobalRef;
import dev.tachyonscript.ir.RecordRef;
import dev.tachyonscript.platform.paper.AdventureTextService;
import dev.tachyonscript.runtime.code.AssembledModule;
import dev.tachyonscript.runtime.code.Assembler;
import dev.tachyonscript.runtime.code.CodeUnit;
import dev.tachyonscript.runtime.code.KeyedConstant;
import dev.tachyonscript.runtime.interpreter.CompiledFunction;
import dev.tachyonscript.runtime.link.LinkEnvironment;
import dev.tachyonscript.runtime.link.LinkException;
import dev.tachyonscript.runtime.link.LinkedModule;
import dev.tachyonscript.runtime.link.Linker;
import dev.tachyonscript.runtime.link.StandaloneEnvironment;
import dev.tachyonscript.runtime.value.GlobalCell;
import dev.tachyonscript.runtime.value.PlayerDataSlot;
import dev.tachyonscript.runtime.value.RecordType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Links scripts with the server's linker, which parses their messages and finds the modules they
 * import. The native functions do nothing and are never called.
 */
final class ScriptLinker {
    private static final KeyedValues ANY_KEY = new KeyedValues() {
        @Override public Object resolve(String key) {
            return key;
        }

        @Override public String keyOf(Object value) {
            return value.toString();
        }
    };

    private final AdventureTextService text = new AdventureTextService();
    private final Map<String, LinkedModule> linked = new HashMap<>();

    /** Why the server refuses the module; empty when it links. Imported modules must be linked first. */
    List<String> link(CompiledModule module) {
        AssembledModule assembled = Assembler.assemble(module.ir());
        try {
            linked.put(module.name(),
                    Linker.link(assembled, bindings(assembled), text, new Environment(module.name())));
            return List.of();
        } catch (LinkException refused) {
            return refused.problems();
        } catch (RuntimeException error) {
            return List.of("Internal error while loading: " + error);
        } catch (StackOverflowError error) {
            // Thousands of nested tags in a message. A server's reload dies on them as well.
            return List.of("Cannot compile a message template: its tags are nested too deeply");
        }
    }

    private static Bindings bindings(AssembledModule module) {
        Bindings.Builder bindings = Bindings.builder();
        Set<ClassType> classes = new HashSet<>();
        Set<ClassType> keyed = new HashSet<>();
        for (CodeUnit unit : module.units()) {
            for (NativeDeclaration declaration : unit.natives()) {
                if (!bindings.isBound(declaration)) bindings.bind(declaration, stub(declaration));
            }
            for (ClassType type : unit.classes()) if (classes.add(type)) bindings.bindType(type, Object.class);
            for (Object reference : unit.referencePool()) {
                if (reference instanceof KeyedConstant constant && keyed.add(constant.type())) bindings.bindKeys(constant.type(), ANY_KEY);
            }
        }
        return bindings.build();
    }

    private static NativeFunction stub(NativeDeclaration declaration) {
        return switch (declaration.returnRepresentation()) {
            case VOID -> (NativeFunction.OfVoid) arguments -> { };
            case INT -> (NativeFunction.OfInt) arguments -> 0;
            case LONG -> (NativeFunction.OfLong) arguments -> 0;
            case FLOAT -> (NativeFunction.OfFloat) arguments -> 0;
            case DOUBLE -> (NativeFunction.OfDouble) arguments -> 0;
            case BOOL -> (NativeFunction.OfBool) arguments -> false;
            case REF -> (NativeFunction.OfRef) arguments -> null;
        };
    }

    /** Like the engine's ModuleEnvironment: a module that did not link has nothing to import. */
    private final class Environment implements LinkEnvironment {
        private final String module;
        private final StandaloneEnvironment own = new StandaloneEnvironment();

        Environment(String module) {
            this.module = module;
        }

        @Override public Object owner() {
            return null;
        }

        @Override public GlobalCell global(GlobalRef ref) {
            if (ref.module().equals(module)) return own.global(ref);
            LinkedModule other = linked.get(ref.module());
            return other == null ? null : other.globals().get(ref.name());
        }

        @Override public PlayerDataSlot playerData(GlobalRef ref) {
            if (ref.module().equals(module)) return own.playerData(ref);
            LinkedModule other = linked.get(ref.module());
            return other == null ? null : other.playerData().get(ref.name());
        }

        @Override public RecordType record(RecordRef ref) {
            if (ref.module().equals(module)) return own.record(ref);
            LinkedModule other = linked.get(ref.module());
            return other == null ? null : other.records().get(ref.name());
        }

        @Override public CompiledFunction function(FunctionRef ref) {
            LinkedModule other = linked.get(ref.module());
            return other == null ? null : other.function(ref.key()).orElse(null);
        }
    }
}
