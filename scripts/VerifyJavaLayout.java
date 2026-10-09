import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

public class VerifyJavaLayout {
    private record Parsed(JavacTask task, CompilationUnitTree unit) {}

    private static Parsed parse(String source) throws Exception {
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var file =
                new SimpleJavaFileObject(
                        URI.create("string:///LayoutSample.java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return source;
                    }
                };
        var task =
                (JavacTask)
                        ToolProvider.getSystemJavaCompiler()
                                .getTask(
                                        null,
                                        null,
                                        diagnostics,
                                        List.of("-proc:none"),
                                        null,
                                        List.of(file));
        var unit = task.parse().iterator().next();
        boolean invalid =
                diagnostics.getDiagnostics().stream()
                        .anyMatch(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR);
        return invalid ? null : new Parsed(task, unit);
    }

    private static Parsed parseSnippet(String source) throws Exception {
        var parsed = parse(source);
        if (parsed != null) {
            return parsed;
        }
        var matcher = Pattern.compile("(?m)^import\\s+[^;\\n]+;[ \\t]*\\n?").matcher(source);
        var imports = new StringBuilder();
        while (matcher.find()) {
            imports.append(matcher.group()).append('\n');
        }
        String body = matcher.replaceAll("");
        var constructor =
                Pattern.compile("(?m)^\\s*(?:public|protected|private)\\s+(\\w+)\\s*\\(")
                        .matcher(body);
        String className = constructor.find() ? constructor.group(1) : "LayoutSample";
        parsed = parse(imports + "class " + className + " {\n" + body + "\n}\n");
        if (parsed != null) {
            return parsed;
        }
        return parse(
                imports
                        + "class LayoutSample {\nvoid example() throws Exception {\n"
                        + body
                        + "\n}\n}\n");
    }

    private static List<String> violations(Parsed parsed) {
        var result = new ArrayList<String>();
        var unit = parsed.unit();
        var positions = Trees.instance(parsed.task()).getSourcePositions();
        new TreeScanner<Void, Void>() {
            long start(Tree tree) {
                return positions.getStartPosition(unit, tree);
            }

            long line(long position) {
                return unit.getLineMap().getLineNumber(position);
            }

            void requireBraces(StatementTree body) {
                if (body != null && !(body instanceof BlockTree)) {
                    result.add("line " + line(start(body)) + ": control-flow body requires braces");
                }
            }

            void separateDeclarations(List<? extends Tree> declarations) {
                var starts = new HashSet<Long>();
                for (Tree tree : declarations) {
                    if (tree instanceof VariableTree && !starts.add(start(tree))) {
                        result.add("line " + line(start(tree)) + ": declare variables separately");
                    }
                }
            }

            void block(BlockTree tree) {
                var statements = tree.getStatements();
                separateDeclarations(statements);
                if (statements.isEmpty()) {
                    return;
                }
                if (line(start(tree)) == line(start(statements.getFirst()))) {
                    result.add("line " + line(start(tree)) + ": put block contents on a new line");
                }
                long closingBrace = positions.getEndPosition(unit, tree) - 1;
                long lastEnd = positions.getEndPosition(unit, statements.getLast()) - 1;
                if (line(closingBrace) == line(lastEnd)) {
                    result.add("line " + line(closingBrace) + ": put closing brace on a new line");
                }
                for (int i = 1; i < statements.size(); i++) {
                    long previousEnd = positions.getEndPosition(unit, statements.get(i - 1)) - 1;
                    if (line(previousEnd) == line(start(statements.get(i)))) {
                        result.add(
                                "line " + line(previousEnd) + ": put each statement on a new line");
                    }
                }
            }

            @Override
            public Void scan(Tree tree, Void unused) {
                if (tree == null) {
                    return null;
                }
                switch (tree) {
                    case IfTree conditional -> {
                        requireBraces(conditional.getThenStatement());
                        if (!(conditional.getElseStatement() instanceof IfTree)) {
                            requireBraces(conditional.getElseStatement());
                        }
                    }
                    case ForLoopTree loop -> {
                        requireBraces(loop.getStatement());
                    }
                    case EnhancedForLoopTree loop -> {
                        requireBraces(loop.getStatement());
                    }
                    case WhileLoopTree loop -> {
                        requireBraces(loop.getStatement());
                    }
                    case DoWhileLoopTree loop -> {
                        requireBraces(loop.getStatement());
                    }
                    case ClassTree type -> {
                        separateDeclarations(type.getMembers());
                    }
                    case BlockTree body -> {
                        block(body);
                    }
                    default -> {}
                }
                return super.scan(tree, unused);
            }
        }.scan(unit, null);
        return result;
    }

    public static void main(String[] args) throws Exception {
        boolean snippets = args.length == 1 && args[0].equals("--snippets");
        if (!snippets && !(args.length == 1 && args[0].equals("--sources"))) {
            throw new IllegalArgumentException(
                    "Use --snippets or --sources; supply file paths on stdin");
        }
        var entries = new String(System.in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        int checked = 0;
        int invalid = 0;
        for (String entry : entries) {
            if (entry.isBlank()) {
                continue;
            }
            String[] parts = entry.split("\t", 2);
            String label = parts[0];
            Path path = Path.of(parts.length == 2 ? parts[1] : parts[0]);
            String source = Files.readString(path);
            Parsed parsed = snippets ? parseSnippet(source) : parse(source);
            if (parsed == null) {
                System.err.println(label + ": cannot parse Java source or fragment");
                invalid++;
                continue;
            }
            var errors = violations(parsed);
            for (String error : errors) {
                System.err.println(label + ": " + error);
            }
            if (!errors.isEmpty()) {
                invalid++;
            }
            checked++;
        }
        System.out.println("Java layout: checked=" + checked + ", invalid=" + invalid);
        if (invalid > 0) {
            System.exit(1);
        }
    }
}
