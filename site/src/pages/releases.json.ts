import snapshot from '../data/releases.json';

export function GET() {
  return new Response(JSON.stringify(snapshot), { headers: { 'Content-Type': 'application/json' } });
}
