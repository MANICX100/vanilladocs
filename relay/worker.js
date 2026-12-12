// Optional self-hosted OAuth endpoint for Google Web application clients.
// Configure CLIENT_ID and CLIENT_SECRET in your own worker environment.
const headers = {
  'Cache-Control': 'no-store',
  'Referrer-Policy': 'no-referrer',
  'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'; base-uri 'none'",
  'X-Content-Type-Options': 'nosniff'
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url)
    const params = url.searchParams
    const reject = () => new Response('Invalid request', { status: 400, headers })
    if (!env.CLIENT_ID || !env.CLIENT_SECRET) return reject()
    if (request.method === 'GET' && url.pathname === '/client')
      return Response.json({ client_id: env.CLIENT_ID }, { headers })

    if (request.method === 'GET' && url.pathname === '/callback') {
      const state = params.get('state') || ''
      if (!/^[A-Za-z0-9_-]{43}$/.test(state)) return reject()
      const query = new URLSearchParams({ state })
      if (params.has('code')) query.set('code', params.get('code'))
      else query.set('error', 'access_denied')
      const target = 'io.github.manicx100.vanilladocs:/oauth2redirect?' + query.toString().replaceAll('&', '&amp;')
      return new Response(`<!doctype html><meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Vanilla Docs</title><h1>Vanilla Docs</h1>
        <p><a href="${target}">Return to Vanilla Docs to finish signing in</a></p>`,
        { headers: { ...headers, 'Content-Type': 'text/html; charset=utf-8' } })
    }

    if (request.method !== 'POST' || url.pathname !== '/token' ||
        !request.headers.get('Content-Type')?.startsWith('application/x-www-form-urlencoded')) return reject()
    const form = new URLSearchParams(await request.text())
    if (form.get('client_id') !== env.CLIENT_ID) return reject()
    const body = new URLSearchParams({ client_id: env.CLIENT_ID, client_secret: env.CLIENT_SECRET })
    const grant = form.get('grant_type')
    body.set('grant_type', grant)
    if (grant === 'authorization_code' && form.get('redirect_uri') === url.origin + '/callback'
        && form.get('code') && /^[A-Za-z0-9_-]{43}$/.test(form.get('code_verifier') || '')) {
      for (const key of ['code', 'code_verifier', 'redirect_uri']) body.set(key, form.get(key))
    } else if (grant === 'refresh_token' && form.get('refresh_token')) {
      body.set('refresh_token', form.get('refresh_token'))
    } else return reject()
    const result = await fetch('https://oauth2.googleapis.com/token', { method: 'POST', body, redirect: 'error' })
    return new Response(result.body, { status: result.status, headers: { ...headers, 'Content-Type': 'application/json' } })
  }
}
