# tools/teavm-patches: fixes to TeaVM

Fixes to TeaVM 0.17.0 the browser build needs before a TeaVM release has them. Each file is TeaVM's
own source (Apache-2.0, header kept), with the change described in its header. `tools/webbuild`
puts this module ahead of TeaVM on its class path, and checks at start-up that these classes won.
Nothing here ships except through TeaVM's compiler.

## Fixes

All are worth reporting upstream (konsoletyper/teavm). Probes run with `app-web/probes/run.sh <Name>`;
tests run on the JVM.

| Class | Bug | What it broke | Check |
| --- | --- | --- | --- |
| `CoroutineTransformation` | Blocks around suspensions used non-null types for values restored as nullable | Module failed to validate (`BanListEntry.serialize`) | — |
| `CoroutineTransformation` | Non-nullable locals read before any set on the save path | "uninitialized non-defaultable local" in reflection callers | `SuspendingReflectionProbe` |
| `CoroutineTransformation` | A block or conditional around a suspension that takes stacked values but leaves none got no type (0.17.0, whose code generator keeps values on the stack) | Module failed to compile (`Entity.updateFluidInteraction`) | `SuspendingConditionProbe` |
| `CoroutineTransformation` | Splitting an if/else around a suspension sent a break out of the then arm into the else arm (latent in 0.16.0; 0.17.0's code generator emits such breaks) | Netty's `AbstractUnsafe.close` called a null executor, so channels never closed or registered | `SuspendingConditionProbe`, `EventLoopProbe` |
| `ClassInitializerInsertionTransformer` | Subclass initialized before its superclass (against JLS 12.4.2) | "Duplicate id value" creating the player | `InitOrderProbe` |
| `TArrayDeque` | Iterator `remove()` skipped the shifted element; removal shifted in a loop | Crash on the first expired particle; slow removals | `ArrayDequeProbe` |
| `TZipFile` | Inflater got no trailing byte at an entry's end | 638 textures lost from a community pack | `ZipFileProbe` |
| `TTemplateCollections` | `Set.of`/`Map.of` lookups compared every element | Slow lookups (ADR 0034) | `ImmutableCollectionsProbe` |
| `StringConcatFactorySubstitutor` | Concatenation called `toString` virtually | Every concatenation, so every exception, became a coroutine | — |
| `WasmGCReferenceQueueDependency` | Polled references typed as plain `WeakReference` | Null trap in Guava's weak maps (Optimize World) | `WeakQueueProbe` |
| `WeakReferenceIntrinsic` | `new WeakReference<>(null)` reached `new WeakRef(null)` | Uncatchable `TypeError` | — |
| `TPath` | `Path.of(URI)` failed for any `file:` URI but `file:///` | The game couldn't find its built-in packs | — |
| `ClassInitElimination` | Interface method calls counted as initializing the interface | A `catch` saw null for an interface constant | — |
| `TDefaultPath` | `resolve` from an empty path, or after the root | Listing resource packs | — |
| `TByteBuffer` | Absolute bulk `put` copied nothing when the source had no bytes after its position | Zero projection matrix; blank sprites | `AbsoluteBulkPutTest` |
| `TFormatter` | `%d` of `MIN_VALUE` printed `--` | A doubled minus sign in formatted numbers | `FormatterTest` |
| `TSortedStreamImpl`, `TSimpleStreamImpl` | Sorted stream kept the source's size estimate | Tab list crashed in multiplayer | `StreamToArrayTest` |
| `WasmGCJsoCommonGenerator` | Functions given to JavaScript weren't exported | Binaryen's `--closed-world` deleted `main` (ADR 0034) | — |
| `WasmGCSupertypeFunctionGenerator` | `instanceof` and casts walked every tag range of a widely implemented interface | Slow type checks at start-up (ADR 0026) | — |
| `CoroutineFunctions`, `WasmGCDependencies` | 0.16.0's coroutines check the fiber with static `isPresentAndSuspending(fiber)`, twice the code of 0.15's `isSuspending()` and called after every call that may suspend; V8 then inlined less of the game | Compatible build 17% slower in the lobby at 4x throttle (ADR 0064) | — |
| `PendingTypes` | 0.17.0 keeps a transition's large pending set as a bit set as long as the highest type index | The points-to analysis ran out of a 20 GB heap compiling the game | — |
| `WasmCodeGenerator` | `instanceof` of a value that is always null threw in the compiler (0.17.0's new code generator) | Compile error | `ArrayInstanceOfProbe` |
| `LoopInvariantMotion` | Moved the null checks `NullnessInformation` adds and then takes out again, so the release build's null-check optimization never settled (0.17.0); also upstream's f596e14b5, which stops moving an instruction that can throw out of a loop | The release build never finished compiling (`Transformation.ensureDecomposed`) | — |
| `ClassInitializerAnalysis` | 0.17.0 counts far fewer initializers as dynamic, so the release build runs them all eagerly from the entry point's, before `main`; kept as 0.16.0 had it, each class initialized on first use as in Java | 1,122 initializers ran at start-up, among them Netty's JCTools queues (whose field lookup throws in the browser) and ones that read properties `LibraryDefaults` hadn't set yet; the game didn't start | — |
| `ReflectionMetadataGenerator`, `WasmGCModuleGenerator` | Reflection setup and start function were single huge functions | V8's optimizer ran out of memory and Chrome killed the tab (ADR 0042) | — |

## JSPI: the Fast build

Not a fix, but a second way to run threads (ADR 0036). TeaVM compiles 81% of this program as
coroutines, which run about 1.5x slower (`CoroutineCostProbe`). JSPI lets the browser keep the
suspended stack instead.

- `AsyncMethodFinder`: with `incari.jspi` set (only in a `--jspi` build), finds no async methods,
  so nothing is compiled as a coroutine.
- `Fiber`: adds `Fiber.Jspi`. Each fiber runs through `WebAssembly.promising`; `suspend` awaits a
  promise through a `WebAssembly.Suspending` import (`app-web`'s `jspi.ts`). `tools/webbuild`'s
  `JspiTransformer` routes `Fiber.suspend` and `Fiber.start` there.

Differences from coroutines:

- A woken thread resumes from a microtask, not inside the call that woke it.
- A JavaScript callback into Java still must not suspend (JSPI traps).
- V8 never frees a suspended stack. So on `pagehide`, `jspi.ts` resumes each waiting fiber with an
  order to end, and it unwinds by trapping, with no Java code run. Without this, every reload
  leaked the whole game.

`JspiProbe` checks threads behave the same in both builds.

## Fixed upstream

TeaVM 0.16.0 has these, so the patches went (ADR 0064): `WasmTypeInference`; `CoroutineTransformation`'s
type after a suspending `c ? a : b`; `TThrowable`'s suppressed array; `Heap` growth; `instanceof Item[]`
(`WasmGCInstructionGenerationVisitor`, `WasmGCSupertypeFunctionGenerator`); the absolute bulk `put` in
`TByteBufferImpl` and `TByteBufferNative`; `TCollections`' set and map views; `TDefaultPath`'s
`iterator` and `equals`. Their probes still run.

TeaVM 0.17.0 has these, so the patches went (ADR 0077): `TObject`'s interrupted `wait()`;
`TCollections`' `unmodifiableCollection`; `TByteBufferImpl` and `TByteBufferNative`'s absolute
`getLong`; `TByteBuffer`'s zeroed `allocateDirect`; `TTemplateCollections`' empty map; `TFormatter`'s
`%%` and `%n`; `ClassInitElimination`'s exception handlers. Their probes and tests still run.

## Invariants

- One class per fix, as close to upstream as possible, the change described here and in the file.
- Drop a patch when the pinned TeaVM has the fix.
- TeaVM's jars carry hppc and Rhino relocated (`org.teavm.hppc`, `org.teavm.rhino`): a copied file's
  imports must be rewritten to them. The relocated jars are compile-only and not transitive, so an
  import of the originals fails here, not in the game's build.

## Tests

```sh
./gradlew :tools:teavm-patches:check
```
