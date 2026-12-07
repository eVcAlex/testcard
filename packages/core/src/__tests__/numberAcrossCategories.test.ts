import { describe, expect, it } from "vitest";
import { numberAcrossCategories } from "../normalise/groupVariants.js";

const page = (...numbers: (number | undefined)[]) => numbers.map((n) => (n === undefined ? {} : { channelNumber: n }));
const numbers = (pages: { channelNumber?: number }[][]) => pages.map((p) => p.map((c) => c.channelNumber));

describe("numberAcrossCategories", () => {
  it("gives back the full list's numbers when every category starts at 1", () => {
    // A provider that lists "Account Information" alone in its first category, then its events from 1 again.
    expect(numbers(numberAcrossCategories([page(1), page(1, 2, 3), page(1, 2)]))).toEqual([[1], [2, 3, 4], [5, 6]]);
  });

  it("keeps numbers that are already unique across the source", () => {
    expect(numbers(numberAcrossCategories([page(1, 2), page(3, 4), page(10)]))).toEqual([[1, 2], [3, 4], [10]]);
  });

  it("keeps a source whose numbers repeat but only one category starts at 1", () => {
    expect(numbers(numberAcrossCategories([page(1, 2), page(2, 3)]))).toEqual([[1, 2], [2, 3]]);
  });

  it("skips channels with no number and moves past a category's highest number", () => {
    expect(numbers(numberAcrossCategories([page(1, undefined, 3), page(), page(1, 2)]))).toEqual([[1, undefined, 3], [], [4, 5]]);
  });
});
