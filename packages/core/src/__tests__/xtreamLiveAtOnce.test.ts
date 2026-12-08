import { afterEach, describe, expect, it, vi } from "vitest";
import { createXtreamAdapter } from "../source/xtream/client.js";
import type { Source } from "../source/types.js";

const source = { id: "s1", kind: "xtream" } as unknown as Source;
const adapter = createXtreamAdapter(async () => ({ baseUrl: "http://panel.test", username: "u", password: "p" }));

const categories = [
  { category_id: "1", category_name: "UK" },
  { category_id: "2", category_name: "Sport" },
  { category_id: "3", category_name: "Empty" },
];
const streams = [
  { stream_id: 10, name: "UK: BBC One", category_id: "1", num: 1, epg_channel_id: "bbc1" },
  { stream_id: 11, name: "UK: BBC One HD", category_id: "1", num: 2, epg_channel_id: "bbc1" },
  { stream_id: 20, name: "Sky Sports", category_id: "2", num: 3, tv_archive: 1, tv_archive_duration: 3 },
  { stream_id: 30, name: "Nowhere", category_id: "9", num: 4 },
];

/** A fake panel: `whole` decides what asking for every channel at once gets. Returns the actions asked for. */
function panel(whole: "list" | "error" | "empty"): string[] {
  const asked: string[] = [];
  vi.stubGlobal("fetch", async (url: string) => {
    const params = new URL(url).searchParams;
    const action = params.get("action") ?? "";
    const category = params.get("category_id");
    asked.push(category === null ? action : `${action}:${category}`);
    if (action === "get_live_categories") return Response.json(categories);
    if (category === null) {
      if (whole === "error") return new Response("no", { status: 500 });
      return Response.json(whole === "empty" ? [] : streams);
    }
    return Response.json(streams.filter((s) => s.category_id === category));
  });
  return asked;
}

async function importAll() {
  const pages = [];
  for await (const page of adapter.importAll(source)) pages.push(page);
  return pages;
}

describe("Xtream live import", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("asks for every channel in one request and gets what a request per category gets", async () => {
    const perCategory = panel("error");
    const slow = await importAll();
    expect(perCategory).toEqual(["get_live_categories", "get_live_streams", "get_live_streams:1", "get_live_streams:2", "get_live_streams:3"]);

    const once = panel("list");
    const fast = await importAll();
    expect(once).toEqual(["get_live_categories", "get_live_streams"]);
    expect(fast).toEqual(slow);
    expect(fast.map((page) => page.channels.length)).toEqual([2, 1, 0]);
  });

  it("falls back to a request per category when the whole list comes back empty", async () => {
    const asked = panel("empty");
    const pages = await importAll();
    expect(asked).toHaveLength(5);
    expect(pages.map((page) => page.channels.length)).toEqual([2, 1, 0]);
  });
});
