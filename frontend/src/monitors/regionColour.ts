const COLOURS = 6

export function regionClass(regions: string[], region: string): string {
  const index = Math.max(0, regions.indexOf(region))
  return `region-${(index % COLOURS) + 1}${index >= COLOURS ? ' dashed' : ''}`
}
