"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import type { GeoJSONSource, Map as MapLibreMap, MapMouseEvent, MapOptions } from "maplibre-gl";
import { useEffect, useRef, useState } from "react";

import "maplibre-gl/dist/maplibre-gl.css";

import type { ZoneBoundary } from "./api";
import styles from "./market-setup.module.css";

/*
 * The coverage zones map (Figma "Admin / Markets / Coverage zones / 1440", node 100:5201), drawn
 * with MapLibre GL JS. The maps provider is not chosen yet (D4), so the map has no basemap and
 * needs no key: a blank background in the console's colours, the market's zones, and the one being
 * drawn. Staff draw a zone by clicking its corners and finishing it; the boundary is also a GeoJSON
 * text field next to the map, which keyboard users and those pasting a boundary use instead.
 * Positions are [longitude, latitude] (RFC 7946); the backend validates the geometry.
 */

export interface MapZone {
  readonly id: string;
  readonly name: string;
  readonly boundary: ZoneBoundary;
}

type Position = [number, number];

const ZONES = "zones";
const DRAFT = "draft";
const SELECTED = "selected";

/** A colour from the design tokens, read where the map is, so the map follows the console's theme. */
function token(element: HTMLElement, name: string): string {
  return getComputedStyle(element).getPropertyValue(name).trim();
}

function blankStyle(element: HTMLElement): NonNullable<MapOptions["style"]> {
  return {
    version: 8,
    sources: {},
    layers: [{ id: "background", type: "background", paint: { "background-color": token(element, "--color-bg-subtle") } }],
  };
}

const featureOf = (id: string, boundary: ZoneBoundary) => ({ type: "Feature" as const, id, properties: { id }, geometry: boundary });

function collection(features: readonly ReturnType<typeof featureOf>[]) {
  return { type: "FeatureCollection" as const, features: [...features] };
}

/** The draft as drawn so far: its corners as points and, from two corners on, the outline. */
function draftData(points: readonly Position[]) {
  const corners = points.map((point) => ({ type: "Feature" as const, properties: {}, geometry: { type: "Point" as const, coordinates: point } }));
  const outline =
    points.length < 2 ? [] : [{ type: "Feature" as const, properties: {}, geometry: { type: "LineString" as const, coordinates: points.length > 2 ? [...points, points[0]] : [...points] } }];
  return { type: "FeatureCollection" as const, features: [...corners, ...outline] };
}

/** Every position of the boundaries, for fitting the map to them. */
function positionsOf(boundaries: readonly ZoneBoundary[]): Position[] {
  return boundaries.flatMap((boundary) => {
    const polygons = boundary.type === "Polygon" ? [boundary.coordinates] : boundary.coordinates;
    return polygons.flatMap((rings) => rings.flatMap((ring) => ring.map(([longitude, latitude]) => [longitude, latitude] as Position)));
  });
}

/** The closed polygon of the corners drawn (the first corner repeated at the end). */
export function polygonOf(points: readonly Position[]): ZoneBoundary | null {
  if (points.length < 3) return null;
  const first = points[0];
  if (first === undefined) return null;
  return { type: "Polygon", coordinates: [[...points, first]] };
}

export function ZoneMap({
  locale,
  zones,
  selected,
  preview,
  onDraw,
}: {
  locale: Locale;
  zones: readonly MapZone[];
  /** The zone being edited, highlighted. */
  selected: string | null;
  /** The boundary in the form, shown highlighted while it is a valid shape. */
  preview: ZoneBoundary | null;
  /** Called with the polygon drawn; absent when the map only shows the zones. */
  onDraw?: (boundary: ZoneBoundary) => void;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const container = useRef<HTMLDivElement>(null);
  const map = useRef<MapLibreMap | null>(null);
  const [ready, setReady] = useState(false);
  const [failed, setFailed] = useState(false);
  const [drawing, setDrawing] = useState(false);
  const [points, setPoints] = useState<readonly Position[]>([]);
  const drawingRef = useRef(drawing);
  useEffect(() => {
    drawingRef.current = drawing;
  }, [drawing]);

  // Create the map once, in the browser only (MapLibre needs WebGL and a worker).
  useEffect(() => {
    const element = container.current;
    if (element === null) return;
    let cancelled = false;
    let created: MapLibreMap | null = null;
    void (async () => {
      try {
        const maplibre = await import("maplibre-gl");
        // The worker file is shipped as an asset of the build; MapLibre would look for it next to
        // its own module, which a bundle does not keep.
        maplibre.setWorkerUrl(new URL("maplibre-gl/dist/maplibre-gl-worker.mjs", import.meta.url).href);
        if (cancelled) return;
        created = new maplibre.Map({ container: element, style: blankStyle(element), center: [0, 0], zoom: 1, attributionControl: false, doubleClickZoom: false });
        created.addControl(new maplibre.NavigationControl({ showCompass: false }), "top-right");
        created.on("load", () => {
          if (created === null) return;
          const fill = token(element, "--color-bg-brand-subtle");
          const line = token(element, "--color-border-brand");
          const highlight = token(element, "--color-bg-warning-subtle");
          const highlightLine = token(element, "--color-border-strong");
          created.addSource(ZONES, { type: "geojson", data: collection([]) });
          created.addSource(SELECTED, { type: "geojson", data: collection([]) });
          created.addSource(DRAFT, { type: "geojson", data: draftData([]) });
          created.addLayer({ id: "zones-fill", type: "fill", source: ZONES, paint: { "fill-color": fill, "fill-opacity": 0.6 } });
          created.addLayer({ id: "zones-line", type: "line", source: ZONES, paint: { "line-color": line, "line-width": 2 } });
          created.addLayer({ id: "selected-fill", type: "fill", source: SELECTED, paint: { "fill-color": highlight, "fill-opacity": 0.7 } });
          created.addLayer({ id: "selected-line", type: "line", source: SELECTED, paint: { "line-color": highlightLine, "line-width": 3 } });
          created.addLayer({ id: "draft-line", type: "line", source: DRAFT, filter: ["==", ["geometry-type"], "LineString"], paint: { "line-color": highlightLine, "line-width": 2, "line-dasharray": [2, 1] } });
          created.addLayer({ id: "draft-corners", type: "circle", source: DRAFT, filter: ["==", ["geometry-type"], "Point"], paint: { "circle-radius": 5, "circle-color": line } });
          map.current = created;
          setReady(true);
        });
        created.on("click", (event: MapMouseEvent) => {
          if (!drawingRef.current) return;
          setPoints((current) => [...current, [event.lngLat.lng, event.lngLat.lat]]);
        });
      } catch {
        if (!cancelled) setFailed(true);
      }
    })();
    return () => {
      cancelled = true;
      created?.remove();
      map.current = null;
    };
  }, []);

  // The market's zones (all but the one in the form) and the one in the form.
  useEffect(() => {
    const current = map.current;
    if (!ready || current === null) return;
    (current.getSource(ZONES) as GeoJSONSource | undefined)?.setData(collection(zones.filter((zone) => zone.id !== selected).map((zone) => featureOf(zone.id, zone.boundary))));
    (current.getSource(SELECTED) as GeoJSONSource | undefined)?.setData(collection(preview === null ? [] : [featureOf(selected ?? "draft", preview)]));
  }, [ready, zones, selected, preview]);

  // Fit the map to what there is to see, when it is ready and when the zone in the form changes.
  useEffect(() => {
    const current = map.current;
    if (!ready || current === null) return;
    const positions = positionsOf(preview !== null ? [preview] : zones.map((zone) => zone.boundary));
    if (positions.length === 0) return;
    const longitudes = positions.map(([longitude]) => longitude);
    const latitudes = positions.map(([, latitude]) => latitude);
    current.fitBounds(
      [
        [Math.min(...longitudes), Math.min(...latitudes)],
        [Math.max(...longitudes), Math.max(...latitudes)],
      ],
      { padding: 40, duration: 0, maxZoom: 15 },
    );
    // Only on readiness and a different zone, not on every edit of the text.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ready, selected]);

  useEffect(() => {
    const current = map.current;
    if (!ready || current === null) return;
    (current.getSource(DRAFT) as GeoJSONSource | undefined)?.setData(draftData(points));
    current.getCanvas().style.cursor = drawing ? "crosshair" : "";
  }, [ready, points, drawing]);

  const finish = () => {
    const polygon = polygonOf(points);
    if (polygon !== null) onDraw?.(polygon);
    setPoints([]);
    setDrawing(false);
  };

  return (
    <div className={styles.mapFrame}>
      <div className={styles.mapToolbar}>
        <p className={`text-body-s ${styles.secondary}`} aria-live="polite">
          {failed ? t("map.failed") : drawing ? t("map.drawingHint", { count: points.length }) : t("map.hint")}
        </p>
        {onDraw === undefined ? null : (
          <div className={styles.buttonRow}>
            {drawing ? (
              <>
                <button type="button" className={`text-label-m ${styles.button}`} onClick={finish} disabled={points.length < 3}>
                  {t("map.finish")}
                </button>
                <button
                  type="button"
                  className={`text-label-m ${styles.buttonSecondary}`}
                  onClick={() => {
                    setPoints([]);
                    setDrawing(false);
                  }}
                >
                  {t("map.cancel")}
                </button>
              </>
            ) : (
              <button type="button" className={`text-label-m ${styles.buttonSecondary}`} onClick={() => setDrawing(true)} disabled={!ready}>
                {t("map.draw")}
              </button>
            )}
          </div>
        )}
      </div>
      <div ref={container} className={styles.mapCanvas} role="region" aria-label={t("map.label")} />
    </div>
  );
}
