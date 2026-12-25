from aiohttp import web
import datetime as dt, hashlib, ssl,base64,os
state={}
files={}
seen=set()
topics=['phoneman.photo.created','phoneman.recording.created','phoneman.sms.received']
def log(*a): print(dt.datetime.now().isoformat(timespec='seconds'),*a,flush=True)
def sha(b): return hashlib.sha256(b).hexdigest()
async def handler(r):
 p=r.path
 if p=='/': return web.Response(text="local test")
 if p=='/v1/login/requests':
  j=await r.json()
  assert j['name']=='phoneman' and sorted(j['publish'])==topics
  assert "actor_kind" not in j and j["subscribe"]==[] and 'subscription_rules' not in j
  state['key']=j['key_hash']
  log('request',j['publish'])
  return web.json_response(dict(request_id='emulator',user_code='TEST',verification_url='https://localhost:18449/v1/login?user_code=TEST',interval=2,expires_at=(dt.datetime.now(dt.timezone.utc)+dt.timedelta(minutes=10)).isoformat()))
 if p=='/v1/login/poll': return web.json_response(dict(status='approved',name='phoneman'))
 if sha(r.headers.get('Authorization','').removeprefix('Bearer ').encode())!=state.get('key'): raise web.HTTPUnauthorized()
 if os.path.exists("offline"): log("offline",p); raise web.HTTPServiceUnavailable()
 if p=="/v1/whoami":
  actor=open("identity.txt").read().strip() if os.path.exists("identity.txt") else "tomun"
  log("identity",actor)
  body=dict(name="phoneman",publish=topics,subscribe=[])
  if actor!="missing": body["actor_kind"]=actor
  return web.json_response(body)
 assert not os.path.exists("identity.txt") or open("identity.txt").read().strip()=="tomun"
 if p=='/v1/files':
  j=await r.json()
  ref='tmf1_'+base64.urlsafe_b64encode(hashlib.sha256(j["message_id"].encode()).digest()).decode().rstrip('=')
  f=files.setdefault(ref,dict(j,b=b'',ready=False))
  assert f['sha256']==j['sha256']
  log('start',j['size'],len(f['b']))
  return web.json_response(dict(file=ref,offset=len(f['b']),status='ready' if f['ready'] else 'uploading'))
 if p=='/v1/files/content':
  ref=r.query['file']
  f=files[ref]
  assert int(r.query['offset'])==len(f['b'])
  f["b"]+=await r.read()
  log("part",len(f["b"]))
  if len(f['b'])==1048576 and not state.get('cut'):
   state['cut']=True
   raise web.HTTPServiceUnavailable()
  return web.json_response(dict(file=ref,offset=len(f['b'])))
 if p=='/v1/files/complete':
  f=files[(await r.json())['file']]
  assert sha(f['b'])==f['sha256'] and len(f['b'])==f['size']
  f['ready']=True
  log("complete",len(f['b']))
  return web.json_response({})
 if p=='/ws':
  ws=web.WebSocketResponse()
  await ws.prepare(r)
  j=await ws.receive_json()
  assert j['kind']=='report' and j['type']=='publish' and j['publisher']=='phoneman' and j['version']==1
  assert 'actor_kind' not in j and j['topic'] in topics and 'subscription_rules' not in j and 'reply_to' not in j
  assert j['recipient']==('imageman' if j['topic']=='phoneman.photo.created' else 'talkman')
  if j['topic']!='phoneman.sms.received':
   f=files[j['payload']['file_id']]
   assert f['message_id']==j['id'] and f['ready']
  else: assert j['payload']['text']
  log('repeat' if j['id'] in seen else 'accepted',j['topic'],j['recipient'])
  seen.add(j['id'])
  await ws.send_json(dict(type='accepted',version=1,publisher='phoneman',id=j['id']))
  return ws
 raise web.HTTPNotFound()
sslctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
sslctx.load_cert_chain('server.crt','server.key')
app=web.Application(client_max_size=2**21)
app.router.add_route('*','/{tail:.*}',handler)
web.run_app(app,host="127.0.0.1",port=18449,ssl_context=sslctx,access_log=None)
