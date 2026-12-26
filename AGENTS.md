# Kora: guide for contributors and coding agents

Kora is a compile-time framework for Java and Kotlin. Java annotation processors and Kotlin KSP symbol processors generate the code an application runs; there is no runtime reflection. Every change ships to every application built on Kora, so a change fixes a proven cause, not the place where the problem became visible.

Before you add or change a component, a module, a configuration key, telemetry, public API or a processor, read [docs/framework-code.md](docs/framework-code.md).

## Find the cause before you change code

The **symptom** is where a problem shows: a compile error in generated code, an unresolved graph dependency, an exception, a red check. The **cause** is the code that first turns a correct state into a wrong one. In Kora the two are usually far apart: generated code that does not compile is the symptom, and the cause is in the generator, in the type model it reads, or in a component that nobody has written yet.

1. **Reproduce.** Build the smallest input that shows the problem on current master and watch it fail. It becomes the test. If it does not fail, report that and change nothing.
2. **Trace back.** Follow the wrong value from the symptom towards its origin, reading each step in the code, until you reach the step whose input is correct and whose output is wrong. Something missing is a cause too: a mapper, a validator or an extension that should exist and does not.
3. **Prove it.** Write the cause down as `file:line` and one sentence, "X happens because Y". From that sentence predict two inputs that are not in the report: one that has to fail for the same reason, and a similar one that has to work. Run both. When a prediction is wrong, the cause is wrong: go back to step 2.
4. **Learn why the code is the way it is.** Before you remove or reverse something, find the commit that added it (`git blame`, `git log -S`), its PR and its tests. In #946 a special case in the Java graph generator was removed as a leftover to make an input compile. The maintainers kept it: that input was never meant to be valid, and #951 reports it with a clear error in both processors.
5. **Look for the same cause elsewhere:** the processor for the other language, sibling generators, other callers of the same helper. Fix it at the point they share. Typealiases in KSP were fixed one processor at a time (#1228, #1232 and others); when a problem comes back in a new place, the question is which shared code lets it through.
6. **Check the fix against the cause.** The reproduction and both predicted inputs pass, the module's tests pass, and with the fix reverted the reproduction fails again.
7. **Prove that the fix breaks nothing.** List the inputs and states that go through the code you changed and work on master: other declarations a generator accepts, other callers, other configurations. Run them before and after the change; every difference is either the bug you are fixing or a regression. For a new thread, lock, wait or `catch`, also run an error, an interrupt, a timeout and a shutdown. #1049 passed its own tests, and a Kafka transaction was committed without the record that had failed to send.

When the same fix turns out to break something for the second time, stop patching it and change the approach, so that what works today keeps going through the old path. In #1031 two versions that replaced the existing masking rules each weakened some of them; the third leaves those rules alone and adds new ones that apply only where none of them matches.

The work is done when you can state the cause, the evidence for it, why the fix belongs where you put it, and where else you looked. The PR description starts with these four and what the change means for users. That includes what they pay for it, with numbers where you can measure them: what gets slower, what stops compiling, what changes in logs and metrics. Runs, measurements and logs follow.

### Signs that a change treats the symptom

Go back to step 2 when the change:

- adds a null check, a default value, a `catch`, a cast or an early return at the place that failed;
- handles the reported input as a special case;
- removes the annotation, type, option or generated code that the error mentions;
- turns an input into an error, or gives it a weaker type, without showing from the documentation or the history that the input was never meant to work;
- adds a retry, a sleep, a longer timeout or a lock without naming the race;
- suppresses a warning, loosens an assertion or deletes a test.

Any of these can be the right fix once the cause is known. Then say where the bad state comes from and why it is legitimate at that point.

A user keeps every feature they had. When the proper fix is larger than the patch, such as writing the missing component or generating correct code for an input the generator cannot handle yet, the proper fix is the task.

### When the problem is complex

A problem is complex when the proven cause leads to any of these:

- the fix changes public API, a configuration key, the contract of generated code, the application graph or component lifecycle;
- the cause sits in shared code, and the fix changes behaviour in several modules;
- there is more than one reasonable solution, and users would notice the difference.

Choose the solution yourself, and let the PR description carry the decision: the possible solutions, what each one costs users, and why you chose this one. When only a part of the change needs such a decision, that part goes into a PR of its own, so it does not hold back the rest.

Two cases start with an issue instead: a new module, and a problem where every solution breaks existing users. The issue gives the reproduction, the cause with its evidence, the possible solutions with what each one costs users, and the one you recommend. Search the existing issues first. You may attach a draft PR with the recommended solution; it stays a draft until the maintainers choose.

### When the cause is not proven

Say so. Report what you reproduced, what you ruled out and how, and what you still do not know. An open question is a useful result; a guess presented as a cause is not.

## A red check is evidence

Compiler warnings, tests, Javadoc and the linters (jakiri for Java, kotachi for Kotlin) report symptoms. Treat a finding like any other: find what in the code it describes, and change the code so that the finding is no longer true. Green is the result of that, not the goal.

- Work from the text of the finding and the code it points at. The linter's source code, its jar and its rule implementations stay closed, and you do not try variants of the code to see which one passes. Knowing how a rule detects a problem leads to code shaped for the detector.
- Ask: would I make this change if the linter did not exist? If the answer is no, the change is a bypass. Typical ones are renaming or splitting code so the pattern no longer matches, adding a caller to keep dead code alive, hiding a call behind reflection or a wrapper, making copies differ slightly, adding a baseline entry or an exclusion, and suppressing a finding that is not proven false.
- Findings print a suggested fix and a comment that suppresses them. The suggested fix is a guess about your code: apply it only when it removes the cause, and check what it does to the behaviour. The suppression is only for a finding you have proven false, as described below.
- The configuration and version of a check never change in the same PR as the code it checks.

### When a finding is false

A false finding needs the same proof as a bug. "The code is fine" is an opinion.

1. Write down what the finding claims about the code, for example "this class is never used" or "this call can block forever".
2. Show that the claim is untrue: the caller it missed, a run, or a test in which the claimed problem cannot happen. When you cannot, the finding stands: go back to its cause.
3. Reduce it to a minimal example without Kora code that gives the same finding, next to a similar one that is reported correctly.
4. Open an issue in [PfauLabs/jakiri](https://github.com/PfauLabs/jakiri/issues) or [PfauLabs/kotachi](https://github.com/PfauLabs/kotachi/issues), after searching the existing ones, open and closed. Give the linter version, the rule, the example, and the proof from step 2.
5. Suppress that one finding at its line, with the comment the linter prints. The reason states the proof in one sentence and links the issue: `// jakiri-ignore[<rule>]: <why the claim is untrue>, <issue link>`. The code itself stays as it is. Remove the comment when a linter version with the fix arrives.
6. List every suppression in the PR description with its proof.

Without the proof and the issue there is no suppression: the check stays red, and the PR says what is still open.

## Java and Kotlin are one feature

Each compile-time feature exists twice: a Java annotation processor (`*-annotation-processor`) and a KSP symbol processor (`*-symbol-processor`). Users of either language see the same behaviour.

- Run the reproduction in both languages. The answer tells you whether the cause is shared.
- A fix goes into both processors in the same PR, with a test on each side it changes. When one side is unaffected, say how you checked.
- When the two disagree, establish which behaviour is correct from the documentation, the tests and the history, then fix the other one.

## Shape of a change

- One problem per PR. Before you start, and again before you update a PR, check that neither master nor an open PR already fixes it. Search by the file and method of the cause: the title of the other PR may describe a different symptom.
- The PR names the closest alternative and says in one or two sentences why it was not chosen.
- Reuse what exists: shared helpers in the module, the test kits and fixtures, existing config types. Search before you add a helper.
- When a processor or generator has to ignore part of its input, it logs a warning that names what is ignored and why.
- An unrelated problem you notice stays out of the change. Mention it in one line of the PR description, or open an issue for it.

## Tests

Tests protect behaviour that users rely on and nothing else covers yet.

- Before writing a test, find the tests that already exercise the code path. Add a case only for behaviour they leave uncovered, next to the tests of the same feature.
- A test compiles user source with the processor, runs the generated code or calls the runtime API, and asserts the result. It fails without the fix.
- The behaviour of a third-party system is checked on that system: a real broker, database or socket, by hand if the test does not go into the PR. A fake repeats your own assumptions about it. In #1035 and #1040 the regressions showed only on a real Kafka broker.
- Build a test from what the module's tests already use: the test kits (`AbstractAnnotationProcessorTest`, `AbstractSymbolProcessorTest`), fixtures and test dependencies.
- The maintainers remove tests that repeat existing coverage, that pin implementation details (a modifier in generated code, the method list of a config interface, a compiler flag), that break on an unrelated change, or that need new test dependencies or hand-written fakes of a third-party client. When a behaviour test for a small fix would need such scaffolding, ship the fix and state in the PR how it was verified.

## Build and test

- The build needs JDK 25, and Gradle itself has to run on it (`JAVA_HOME`); use the Gradle wrapper.
- Modules are listed in `settings.gradle`, and a Gradle path follows the directory: `./gradlew :json:json-annotation-processor:test --tests '*EnumTest'`.
- CI splits modules into buckets in `gradle/ci-tests.gradle` and runs `classes-<bucket>`, `javadoc-<bucket>`, `testClasses-<bucket>` and `test-<bucket>`. Annotation processors go to `codegen-java`, symbol processors and KSP extensions to `codegen-kotlin`, and modules not listed by name to `other`. Javadoc is part of CI, so run `javadoc-<bucket>` for every bucket you touch.
- Database, Kafka and Redis tests start containers through the JUnit extensions in `internal/test-*`, so Docker must be running.
- Generated code compiles without warnings in both languages. The processor test kits let warnings pass and do not print them, so check for them in your test: `compileResult.warnings()` in an `AbstractAnnotationProcessorTest`, and `allWarningsAsErrors = true` in an `AbstractSymbolProcessorTest`, where it is off by default.
