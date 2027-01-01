package sa.bayti.home;

/**
 * Which photos the carousel's dots stand for, as plain arithmetic so that tests/carousel_dots_test.py can check it without Android.
 * Up to 12 photos have a dot each. More are split into pages of nearly the same size, and the dots are those of the page the photo is
 * on: each step moves the highlight to the next dot. (Dots that slid along with the photo kept the highlight in the middle: it did not move.)
 */
final class CarouselDots {
    private CarouselDots() { }

    static final int MOST = 12;

    /** @return {the first photo that has a dot, how many dots} for photo i (from 0) of n */
    static int[] page(int i, int n) {
        int pages = (n + MOST - 1) / MOST;
        if (pages <= 1) return new int[]{0, Math.max(0, n)};
        int size = (n + pages - 1) / pages, first = i / size * size;
        return new int[]{first, Math.min(size, n - first)};
    }
}
