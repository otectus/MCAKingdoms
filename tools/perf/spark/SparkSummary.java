import me.lucko.spark.proto.SparkSamplerProtos.SamplerData;
import me.lucko.spark.proto.SparkSamplerProtos.StackTraceNode;
import me.lucko.spark.proto.SparkSamplerProtos.ThreadNode;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Summarises a saved .sparkprofile for one thread: total sampled time, the inclusive time of frames whose class starts
 * with a prefix (counted once per stack, outermost), and the top methods of that prefix by inclusive time.
 * usage: java -cp spark.jar:. SparkSummary <profile> [thread=Server thread] [prefix=dev.otectus.mcakingdoms]
 */
public final class SparkSummary {
    static double sum(List<Double> times) { double t = 0; for (double d : times) t += d; return t; }

    public static void main(String[] args) throws Exception {
        SamplerData data = SamplerData.parseFrom(ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))));
        String threadName = args.length > 1 ? args[1] : "Server thread";
        String prefix = args.length > 2 ? args[2] : "dev.otectus.mcakingdoms";
        for (ThreadNode thread : data.getThreadsList()) {
            if (!thread.getName().equals(threadName)) continue;
            List<StackTraceNode> nodes = thread.getChildrenList();
            double totalSum = 0;
            for (int root : thread.getChildrenRefsList()) totalSum += sum(nodes.get(root).getTimesList());
            final double total = totalSum;
            Map<String, Double> inclusive = new HashMap<>();
            double[] outermost = {0};
            for (int root : thread.getChildrenRefsList()) walk(nodes, root, prefix, false, new HashSet<>(), inclusive, outermost);
            System.out.printf("thread %s: sampled %.0f ms; frames %s* inclusive (outermost) %.0f ms = %.2f%%%n", threadName, total, prefix,
                    outermost[0], 100 * outermost[0] / total);
            inclusive.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).limit(25)
                    .forEach(e -> System.out.printf("  %6.2f%%  %s%n", 100 * e.getValue() / total, e.getKey()));
        }
    }

    static void walk(List<StackTraceNode> nodes, int index, String prefix, boolean inside, Set<String> onPath, Map<String, Double> inclusive, double[] outermost) {
        StackTraceNode node = nodes.get(index);
        String name = node.getClassName() + "." + node.getMethodName();
        boolean match = node.getClassName().startsWith(prefix);
        double time = sum(node.getTimesList());
        if (match && !inside) outermost[0] += time;
        boolean added = match && onPath.add(name);
        if (added) inclusive.merge(name, time, Double::sum);
        for (int child : node.getChildrenRefsList()) walk(nodes, child, prefix, inside || match, onPath, inclusive, outermost);
        if (added) onPath.remove(name);
    }
}
