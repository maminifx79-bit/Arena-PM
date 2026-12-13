from fastapi import FastAPI

app = FastAPI(title="Avaye Kar", version="1.0.0-dev", docs_url=None, redoc_url=None)


@app.get("/v1/health")
async def health() -> dict[str, str]:
    return {"status": "ok", "version": app.version}
