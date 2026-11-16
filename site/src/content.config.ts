import { defineCollection } from "astro:content";
import { glob } from "astro/loaders";
import { docsSchema } from "@astrojs/starlight/schema";

// Site pages live in site/src/content/docs/. Plugin pages live in plugins/<name>/docs/
// and are served under /reference/<file>/.
const docsRoot = "site/src/content/docs/";

export const collections = {
  docs: defineCollection({
    loader: glob({
      base: "..",
      pattern: [`${docsRoot}**/[^_]*.{md,mdx}`, "plugins/*/docs/[^_]*.md"],
      generateId: ({ entry }) =>
        entry.startsWith(docsRoot)
          ? entry.slice(docsRoot.length).replace(/\.mdx?$/, "").replace(/(^|\/)index$/, "")
          : `reference/${entry.split("/").pop()!.replace(/\.md$/, "")}`,
    }),
    schema: docsSchema(),
  }),
};
