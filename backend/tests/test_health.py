from fastapi.testclient import TestClient

from app.main import app


def test_health_without_credentials():
    with TestClient(app) as client:
        response = client.get("/v1/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok", "version": app.version}
