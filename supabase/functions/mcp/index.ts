// Supabase Edge Function entry for the Virlin MCP server (phase 1, read only).
// Deploy with JWT verification OFF: the function checks tokens itself, and the unauthenticated
// discovery request must reach it so Claude can find the sign-in server.
import 'jsr:@supabase/functions-js/edge-runtime.d.ts'
import { handleRequest } from './server.ts'

const supabaseUrl = Deno.env.get('SUPABASE_URL')!
const anonKey = Deno.env.get('SUPABASE_ANON_KEY')!

Deno.serve((req) => handleRequest(req, { supabaseUrl, anonKey }))
