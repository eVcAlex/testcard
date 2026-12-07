import { describe, expect, it } from "vitest";
import { splitTitle } from "../normalise/splitTitle.js";

describe("splitTitle", () => {
  it("drops the catalogue tag and reads the year", () => {
    expect(splitTitle("4K-TOP - Corina (2025)")).toEqual({ title: "Corina", year: "2025", is4k: true });
  });

  it("drops a country tag that follows the year", () => {
    expect(splitTitle("Dune: Prophecy (2024) (US)")).toEqual({ title: "Dune: Prophecy", year: "2024", is4k: false });
  });

  it("leaves a plain title alone", () => {
    expect(splitTitle("Heat")).toEqual({ title: "Heat", year: null, is4k: false });
  });

  it("drops the pipe prefix most panels put on every title", () => {
    expect(splitTitle("EN| Millionaire Hot Seat")).toEqual({ title: "Millionaire Hot Seat", year: null, is4k: false });
    expect(splitTitle("EN | Babies (2024)")).toEqual({ title: "Babies", year: "2024", is4k: false });
    expect(splitTitle("4K-EN|The Box")).toEqual({ title: "The Box", year: null, is4k: true });
  });

  it("drops square-bracket tags after the year, or before it", () => {
    expect(splitTitle("The Grand Tour (2026) [MULTI-SUB]")).toEqual({ title: "The Grand Tour", year: "2026", is4k: false });
    expect(splitTitle("EN| Dune [4K] (2021)")).toEqual({ title: "Dune", year: "2021", is4k: true });
    expect(splitTitle("Heat (1995) (US) [MULTI-SUB]")).toEqual({ title: "Heat", year: "1995", is4k: false });
  });

  it("keeps a title that is nothing but a tag", () => {
    expect(splitTitle("[MULTI-SUB]").title).toBe("[MULTI-SUB]");
    expect(splitTitle("EN|").title).toBe("EN|");
  });

  it("does not take a lower-case word or a long tag as a prefix", () => {
    expect(splitTitle("Love | Death (2019)").title).toBe("Love | Death");
    expect(splitTitle("ABCDEFGHIJKLMN| Title").title).toBe("ABCDEFGHIJKLMN| Title");
  });
});
