package sa.bayti.home;

/** Prints CarouselDots' answers for tests/carousel_dots_test.py: "n i first count", for every photo of 1 to 100. */
public class CarouselDotsRun {
    public static void main(String[] a) {
        for (int n = 1; n <= 100; n++) for (int i = 0; i < n; i++) {
            int[] p = CarouselDots.page(i, n);
            System.out.println(n + " " + i + " " + p[0] + " " + p[1]);
        }
    }
}
