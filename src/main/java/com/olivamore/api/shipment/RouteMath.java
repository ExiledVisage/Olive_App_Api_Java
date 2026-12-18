package com.olivamore.api.shipment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Rotanin sadelestirilmesi (Douglas-Peucker) ve uzunlugu; kisa mesafede yer duz sayilir. */
final class RouteMath {

	private static final double METERS_PER_DEGREE = 111_320;

	/** Rotadan bundan az sapan nokta atilir; duran aracin GPS titremesi de boylece kaybolur. */
	private static final double TOLERANCE_METERS = 15;

	record Point(double lat, double lon, LocalDateTime at) {
	}

	private record Range(int first, int last) {
	}

	private RouteMath() {
	}

	static List<Point> simplify(List<Point> points) {
		if (points.size() < 3) {
			return points;
		}
		boolean[] keep = new boolean[points.size()];
		keep[0] = true;
		keep[points.size() - 1] = true;
		Deque<Range> ranges = new ArrayDeque<>();
		ranges.push(new Range(0, points.size() - 1));
		while (!ranges.isEmpty()) {
			Range range = ranges.pop();
			double farthest = TOLERANCE_METERS;
			int at = -1;
			for (int i = range.first() + 1; i < range.last(); i++) {
				double distance = offset(points.get(i), points.get(range.first()), points.get(range.last()));
				if (distance > farthest) {
					farthest = distance;
					at = i;
				}
			}
			if (at > 0) {
				keep[at] = true;
				ranges.push(new Range(range.first(), at));
				ranges.push(new Range(at, range.last()));
			}
		}
		List<Point> kept = new ArrayList<>();
		for (int i = 0; i < keep.length; i++) {
			if (keep[i]) {
				kept.add(points.get(i));
			}
		}
		return kept;
	}

	static BigDecimal kilometers(List<Point> points) {
		double meters = 0;
		for (int i = 1; i < points.size(); i++) {
			Point from = points.get(i - 1);
			meters += Math.hypot(x(points.get(i), from), y(points.get(i), from));
		}
		return BigDecimal.valueOf(meters / 1000).setScale(2, RoundingMode.HALF_UP);
	}

	/** Noktanin parcaya uzakligi, metre. */
	private static double offset(Point point, Point start, Point end) {
		double px = x(point, start);
		double py = y(point, start);
		double ex = x(end, start);
		double ey = y(end, start);
		double length = ex * ex + ey * ey;
		double along = length == 0 ? 0 : Math.clamp((px * ex + py * ey) / length, 0.0, 1.0);
		return Math.hypot(px - along * ex, py - along * ey);
	}

	private static double x(Point point, Point origin) {
		return (point.lon() - origin.lon()) * METERS_PER_DEGREE * Math.cos(Math.toRadians(origin.lat()));
	}

	private static double y(Point point, Point origin) {
		return (point.lat() - origin.lat()) * METERS_PER_DEGREE;
	}

}
