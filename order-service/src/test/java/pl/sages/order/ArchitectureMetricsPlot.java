package pl.sages.order;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import org.knowm.xchart.AnnotationText;
import org.knowm.xchart.BitmapEncoder;
import org.knowm.xchart.XYChart;
import org.knowm.xchart.XYChartBuilder;
import org.knowm.xchart.XYSeries;
import org.knowm.xchart.style.Styler;
import org.knowm.xchart.style.markers.SeriesMarkers;

public class ArchitectureMetricsPlot {
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("Podaj ścieżkę CSV i ścieżkę wynikowego PNG");
        }
        System.setProperty("java.awt.headless", "true");
        var components = read(Path.of(args[0]));
        var chart = draw(components);
        var output = Path.of(args[1]).toAbsolutePath();
        Files.createDirectories(output.getParent());
        BitmapEncoder.saveBitmap(chart, output.toString(), BitmapEncoder.BitmapFormat.PNG);
        System.out.println("Wykres: " + output);
    }

    static List<Component> read(Path csv) throws IOException {
        var lines = Files.readAllLines(csv);
        if (lines.isEmpty() || !lines.getFirst().equals("component,Ca,Ce,A,I,D")) {
            throw new IllegalArgumentException("Oczekiwany nagłówek: component,Ca,Ce,A,I,D");
        }
        var result = new ArrayList<Component>();
        var names = new HashSet<String>();
        for (String line : lines.subList(1, lines.size())) {
            String[] fields = line.split(",", -1);
            if (fields.length != 6 || fields[0].isBlank() || !names.add(fields[0])) {
                throw new IllegalArgumentException("Niepoprawny lub powtórzony komponent: " + line);
            }
            double ca = Double.parseDouble(fields[1]);
            double ce = Double.parseDouble(fields[2]);
            double a = Double.parseDouble(fields[3]);
            double i = Double.parseDouble(fields[4]);
            double d = Double.parseDouble(fields[5]);
            if (!count(ca)
                    || !count(ce)
                    || !ratio(a)
                    || !ratio(i)
                    || !ratio(d)
                    || Math.abs(d - Math.abs(a + i - 1)) > 0.0002) {
                throw new IllegalArgumentException("Niepoprawne metryki: " + line);
            }
            result.add(new Component(fields[0], a, i, d));
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("CSV nie zawiera komponentów");
        }
        return List.copyOf(result);
    }

    private static boolean count(double value) {
        return Double.isFinite(value) && value >= 0 && value == Math.rint(value);
    }

    private static boolean ratio(double value) {
        return Double.isFinite(value) && value >= 0 && value <= 1;
    }

    static XYChart draw(List<Component> components) {
        var chart =
                new XYChartBuilder()
                        .width(1000)
                        .height(760)
                        .title("Metryki architektury komponentów")
                        .xAxisTitle("Niestabilność (I)")
                        .yAxisTitle("Abstrakcyjność (A)")
                        .build();
        var style = chart.getStyler();
        style.setXAxisMin(0.0);
        style.setXAxisMax(1.0);
        style.setYAxisMin(0.0);
        style.setYAxisMax(1.0);
        style.setLegendPosition(Styler.LegendPosition.OutsideS);
        style.setLegendLayout(Styler.LegendLayout.Vertical);
        style.setPlotBackgroundColor(Color.WHITE);
        style.setChartBackgroundColor(Color.WHITE);
        style.setMarkerSize(12);
        style.setXAxisDecimalPattern("0.0");
        style.setYAxisDecimalPattern("0.0");
        style.setLocale(Locale.ROOT);
        line(
                chart,
                "Ciąg główny: A + I = 1",
                new double[] {0, 1},
                new double[] {1, 0},
                new Color(59, 130, 246),
                true);
        line(
                chart,
                "Dolna granica",
                new double[] {0, 0.5},
                new double[] {0.5, 0},
                Color.RED,
                false);
        line(
                chart,
                "Górna granica",
                new double[] {0.5, 1},
                new double[] {1, 0.5},
                Color.RED,
                false);
        chart.addAnnotation(new AnnotationText("Strefa bólu / trudne do zmiany", 0.23, 0.1, false));
        chart.addAnnotation(new AnnotationText("Strefa bezużyteczności", 0.78, 0.91, false));
        for (var component : components) {
            String label =
                    String.format(
                            Locale.ROOT,
                            "%s (A=%.4f, I=%.4f, D=%.4f)",
                            component.name(),
                            component.abstractness(),
                            component.instability(),
                            component.distance());
            chart.addSeries(
                            label,
                            new double[] {component.instability()},
                            new double[] {component.abstractness()})
                    .setXYSeriesRenderStyle(XYSeries.XYSeriesRenderStyle.Scatter);
        }
        return chart;
    }

    private static void line(
            XYChart chart, String name, double[] x, double[] y, Color color, boolean legend) {
        var series = chart.addSeries(name, x, y);
        series.setMarker(SeriesMarkers.NONE);
        series.setLineColor(color);
        series.setLineWidth(3);
        series.setShowInLegend(legend);
    }

    record Component(String name, double abstractness, double instability, double distance) {}
}
