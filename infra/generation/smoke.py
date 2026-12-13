"""Drive a deterministic generation fixture through the real Core, worker, Rusta and RustFS."""

import hashlib
import json
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor

from fixture import CREATE, DENY, EDIT

API = os.environ.get("PLAYLY_SMOKE_API", "http://127.0.0.1:8080/api/v1")
PUBLIC_API = os.environ.get("PLAYLY_SMOKE_PUBLIC_API", API)
ALL_MODES = os.environ.get("PLAYLY_SMOKE_MOCK_MODES") == "true"
BASE_COST = 10 if ALL_MODES else 1
TEST_PROMO = os.environ.get("PLAYLY_SMOKE_TEST_PROMO") == "true"


def call(path, method="GET", data=None, token=None, key=None, installation=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if key:
        headers["Idempotency-Key"] = key
    if installation:
        headers["X-PlayLy-Installation"] = installation
    with urllib.request.urlopen(urllib.request.Request(
        API + path, None if data is None else json.dumps(data).encode(), headers, method=method,
    ), timeout=20) as response:
        return json.load(response)


def expect_error(status, path):
    try:
        call(path)
    except urllib.error.HTTPError as error:
        assert error.code == status, error.code
    else:
        raise AssertionError(f"Expected status {status} for {path}")


def generation(game, token, prompt, base=None, mode="BASE", cost=BASE_COST):
    key = str(uuid.uuid4())
    path = f"/games/{game}/generations"
    data = {"prompt": prompt, "mode": mode}
    before = call("/me/wallet", token=token)["balance"]
    if base:
        data["baseVersionId"] = base
    accepted = call(path, "POST", data, token, key)
    assert accepted["mode"] == mode and accepted["coinsReserved"] == 50, accepted
    assert accepted["status"] == "QUEUED", accepted
    assert accepted["deadlineAt"] == "9999-12-31T23:59:59Z", accepted
    assert accepted["progress"]["steps"][0]["phase"] == "QUEUE", accepted
    assert accepted["progress"]["remainingStages"] > 0, accepted
    assert call(path, "POST", data, token, key)["id"] == accepted["id"]
    try:
        call(path, "POST", {**data, "mode": "PLUS" if mode == "BASE" else "BASE"}, token, key)
    except urllib.error.HTTPError as error:
        assert error.code == 409 and json.load(error)["code"] == "IDEMPOTENCY_KEY_REUSED"
    else:
        raise AssertionError("Reused key accepted a different generation mode")
    for _ in range(100):
        result = call(f"/generations/{accepted['id']}", token=token)
        if result["status"] in {"SUCCEEDED", "FAILED"}:
            expected_cost = cost if result["status"] == "SUCCEEDED" else 0
            assert result["coinsSpent"] == expected_cost, result
            assert call("/me/wallet", token=token)["balance"] == before - expected_cost
            assert result["progress"]["remainingStages"] == 0, result
            steps = result["progress"]["steps"]
            if result["status"] == "SUCCEEDED":
                assert steps[-1]["phase"] == "PACKAGE_VERIFICATION", steps
                assert all(step["state"] == "COMPLETED" and step["elapsedSeconds"] >= 0 for step in steps), steps
            else:
                assert any(step["state"] == "FAILED" and step["elapsedSeconds"] >= 0 for step in steps), steps
            return result
        time.sleep(1)
    raise AssertionError("Generation timed out")


def package(game, version, token=None):
    result = call(f"/games/{game}/versions/{version}/package", token=token)
    assert result["gameSpecVersion"] == "2.0"
    assert result["runtimeVersion"] == "2.0.0"
    assert not ({"sourceArchive", "validationReport", "reportSignature"} & result.keys())
    paths = set()
    for entry in [result["gameSpec"], *result["assets"]]:
        assert not ({"bucket", "key"} & entry.keys())
        url = entry["url"]
        parsed = urllib.parse.urlsplit(url)
        assert parsed._replace(query="").geturl() == PUBLIC_API + "/game-files"
        with urllib.request.urlopen(API + "/game-files?" + parsed.query, timeout=20) as response:
            assert response.headers.get_content_type() == "application/octet-stream"
            assert response.headers["Content-Disposition"] == "attachment"
            assert response.headers["Cache-Control"] == "no-store"
            body = response.read()
        assert hashlib.sha256(body).hexdigest() == entry["sha256"]
        assert len(body) == entry["sizeBytes"] and entry["path"] not in paths
        paths.add(entry["path"])
    assert {"game.json", "index.html"} <= paths
    return result


def sign_in():
    email = f"fixture-{uuid.uuid4()}@example.com"
    mailpit = os.environ.get("PLAYLY_SMOKE_MAILPIT", "http://127.0.0.1:8025")
    challenge = call("/auth/email/code", "POST", {"email": email})
    query = urllib.parse.urlencode({"query": f"to:{email}"})
    for _ in range(20):
        with urllib.request.urlopen(f"{mailpit}/api/v1/search?{query}", timeout=5) as response:
            messages = json.load(response)["messages"]
        if messages:
            with urllib.request.urlopen(f"{mailpit}/api/v1/message/{messages[0]['ID']}", timeout=5) as response:
                body = json.load(response)["Text"]
            code = re.search(r"\b[0-9]{6}\b", body).group()
            return call("/auth/email/verify", "POST", {
                "challengeId": challenge["challengeId"], "code": code,
            })["tokens"]["accessToken"]
        time.sleep(0.25)
    raise AssertionError("PlayLy did not send a code to Mailpit")


def main():
    token = sign_in()
    wallet = call("/me/wallet", token=token)
    assert wallet["balance"] == 100 and wallet["dailyBonusAvailable"], wallet
    for _ in range(2):
        bonus = call("/me/wallet/daily-bonus", "POST", token=token)
        assert bonus["balance"] == 110 and not bonus["dailyBonusAvailable"], bonus

    title = "PlayLy Smoke " + str(uuid.uuid4())[:8]
    game = call("/games", "POST", {"title": title, "description": ""}, token)["id"]
    first = generation(game, token, CREATE)
    assert first["status"] == "SUCCEEDED", first
    first_version = first["resultVersionId"]
    expect_error(404, f"/games/{game}/versions/{first_version}/package")
    old = package(game, first_version, token)
    query = urllib.parse.urlsplit(old["gameSpec"]["url"]).query
    expect_error(404, "/game-files")
    expect_error(404, "/game-files?" + query.replace("token=", "token=0", 1))
    second = generation(game, token, EDIT, first_version)
    assert second["status"] == "SUCCEEDED", second
    second_version = second["resultVersionId"]
    assert first_version != second_version
    new = package(game, second_version, token)
    assert {file["sha256"] for file in old["assets"]} != {file["sha256"] for file in new["assets"]}
    denied = generation(game, token, DENY)
    assert denied["status"] == "FAILED" and denied["error"]["code"] == "UNSUPPORTED_GAME_REQUEST", denied
    versions = call(f"/games/{game}/versions", token=token)["items"]
    assert [item["id"] for item in versions] == [second_version, first_version]
    call(f"/games/{game}/publication", "PUT", {"versionId": second_version}, token)
    public = package(game, second_version)
    assert public["versionId"] == second_version
    expect_error(404, f"/games/{game}/versions/{first_version}/package")
    game_path = f"/games/{game}"
    saved = call(game_path + "/favorite", "PUT", token=token)
    assert saved["favorited"] and saved["stats"]["favorites"] == 1, saved
    assert call(game_path + "/favorite", "PUT", token=token)["stats"]["favorites"] == 1
    assert [item["id"] for item in call("/me/favorites", token=token)["items"]] == [game]
    assert not call(game_path)["favorited"]
    removed = call(game_path + "/favorite", "DELETE", token=token)
    assert not removed["favorited"] and removed["stats"]["favorites"] == 0, removed
    assert not call("/me/favorites", token=token)["items"]

    play = f"{game_path}/versions/{second_version}/play"
    guest = str(uuid.uuid4())
    for _ in range(2):
        assert call(play, "PUT", installation=guest)["players"] == 1
    for _ in range(2):
        assert call(play, "PUT", token=token)["players"] == 2
    assert call(game_path)["stats"]["players"] == 2

    if ALL_MODES:
        assert generation(game, token, CREATE, mode="ECONOM", cost=0)["status"] == "SUCCEEDED"
        assert generation(game, token, CREATE, mode="PREMIUM", cost=40)["status"] == "SUCCEEDED"
        assert generation(game, token, CREATE, mode="PLUS", cost=25)["status"] == "SUCCEEDED"
        try:
            call(game_path + "/generations", "POST", {"prompt": CREATE}, token, str(uuid.uuid4()))
        except urllib.error.HTTPError as error:
            assert error.code == 402 and json.load(error)["code"] == "INSUFFICIENT_COINS"
        else:
            raise AssertionError("Generation started without enough coins")
        assert call("/me/wallet", token=token)["balance"] == 25
    if TEST_PROMO:
        path = "/me/wallet/promo"
        balance = call("/me/wallet", token=token)["balance"]

        def redeem(code):
            try:
                return call(path, "POST", {"code": code}, token)
            except urllib.error.HTTPError as error:
                assert error.code == 409 and json.load(error)["code"] == "PROMO_ALREADY_REDEEMED"
                return None

        with ThreadPoolExecutor(max_workers=2) as pool:
            redemptions = [item for item in pool.map(redeem, (" listly ", "LISTLY")) if item is not None]
        assert len(redemptions) == 1 and redemptions[0]["coinsAdded"] == 1_000_000, redemptions
        assert call("/me/wallet", token=token)["balance"] == balance + 1_000_000
    print(f"Published and verified {title} ({game})")


if __name__ == "__main__":
    main()
