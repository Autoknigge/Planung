import json, os
from google.oauth2 import service_account
from googleapiclient.discovery import build
cred = service_account.Credentials.from_service_account_info(json.loads(os.environ["PLAY_JSON"]), scopes=["https://www.googleapis.com/auth/androidpublisher"])
svc = build("androidpublisher", "v3", credentials=cred, cache_discovery=False)
pkg=os.environ["PACKAGE"]
e=svc.edits().insert(packageName=pkg,body={}).execute()["id"]
for t in svc.edits().tracks().list(packageName=pkg,editId=e).execute().get("tracks",[]):
    print(json.dumps(t,ensure_ascii=False))
