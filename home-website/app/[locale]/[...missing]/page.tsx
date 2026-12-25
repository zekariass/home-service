import { notFound } from "next/navigation";

// Every path under a language that no route matches: the 404 page inside the site's layout.
export default function Missing() {
  notFound();
}
