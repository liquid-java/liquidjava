package liquidjava.api;

import java.io.File;
import java.util.Arrays;

import liquidjava.diagnostics.DebugLog;
import liquidjava.diagnostics.Diagnostics;
import liquidjava.diagnostics.errors.CustomError;
import liquidjava.diagnostics.warnings.CustomWarning;
import liquidjava.processor.RefinementProcessor;
import liquidjava.processor.context.ContextHistory;
import liquidjava.rj_language.ast.formatter.ArgumentDisplayNames;
import liquidjava.rj_language.ast.formatter.FieldDisplayNames;
import liquidjava.specification.Refinement;
import picocli.CommandLine;
import spoon.Launcher;
import spoon.compiler.Environment;
import spoon.processing.ProcessingManager;
import spoon.reflect.declaration.CtPackage;
import spoon.reflect.factory.Factory;
import spoon.support.QueueProcessingManager;

public class CommandLineLauncher {

    private static final Diagnostics diagnostics = Diagnostics.getInstance();
    private static final ContextHistory contextHistory = ContextHistory.getInstance();
    public static final CommandLineArgs cmdArgs = new CommandLineArgs();

    public static void main(String[] args) {
        int exitCode = run(args);
        // exit only on failure, so a passing run under `mvn exec:java` does not stop Maven early
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    /**
     * Runs the command line verifier and returns the process exit status: 1 if verification reported an error, 0
     * otherwise. Unlike {@link #launch(String...)}, which the language server calls, this is only for the command line.
     */
    public static int run(String... args) {
        CommandLine cmd = new CommandLine(cmdArgs);
        cmd.parseArgs(args);

        if (cmd.isUsageHelpRequested()) {
            cmd.usage(System.out);
            return 0;
        }

        if (cmd.isVersionHelpRequested()) {
            System.out.println("liquidjava " + cmdArgs.getVersionString());
            return 0;
        }

        launch(cmdArgs.paths.stream().toArray(String[]::new));

        // print diagnostics
        if (diagnostics.foundWarning()) {
            System.out.println(diagnostics.getWarningOutput());
        }
        if (diagnostics.foundError()) {
            System.out.println(diagnostics.getErrorOutput());
            return 1;
        }

        System.out.println("Correct! Passed Verification.");
        return 0;
    }

    public static void launch(String... paths) {
        System.out.println("Running LiquidJava on: " + Arrays.toString(paths).replaceAll("[\\[\\]]", ""));

        diagnostics.clear();
        contextHistory.clearHistory();
        FieldDisplayNames.clear();
        ArgumentDisplayNames.clear();
        Launcher launcher = new Launcher();
        for (String path : paths) {
            if (!new File(path).exists()) {
                diagnostics.add(new CustomError("The path " + path + " was not found"));
                return;
            }
            launcher.addInputResource(path);
        }

        Environment env = launcher.getEnvironment();
        env.setNoClasspath(true);
        env.setSourceClasspath(
                new String[] { new File(Refinement.class.getProtectionDomain().getCodeSource().getLocation().getFile())
                        .getAbsolutePath() });
        int complianceLevel = ComplianceLevel.resolve(paths);
        if (DebugLog.enabled())
            System.out.println("Java compliance level: " + complianceLevel);
        env.setComplianceLevel(complianceLevel);

        boolean buildSuccess = launcher.getModelBuilder().build();
        if (!buildSuccess && (env.getErrorCount() > 0 || env.getWarningCount() > 0)) {
            diagnostics.add(new CustomWarning("Java compilation encountered issues. Verification may be affected."));
        }

        final Factory factory = launcher.getFactory();
        final ProcessingManager processingManager = new QueueProcessingManager(factory);
        final RefinementProcessor processor = new RefinementProcessor(factory);
        processingManager.addProcessor(processor);

        // analyze all packages
        CtPackage root = factory.Package().getRootPackage();
        if (root != null)
            processingManager.process(root);
    }
}
