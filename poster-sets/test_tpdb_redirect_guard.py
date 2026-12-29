#!/usr/bin/env python3
"""A removed TPDB set redirects to the homepage (HTTP 200); that must never parse as a set."""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from bs4 import BeautifulSoup

import core
from core import ensure_tpdb_page_not_redirected

GRID = (
    '<div class="row d-flex flex-wrap m-0 w-100 mx-n1 mt-n1">'
    '<div class="col-6 col-lg-2 p-1">'
    '<a class="text-white" data-toggle="tooltip" data-placement="top" title="Movie"></a>'
    '<div class="overlay" data-poster-id="778133"></div>'
    '<p class="p-0 mb-1 text-break">Some Brand New Movie (2026)</p></div></div>'
)


def _soup(final_url: str) -> BeautifulSoup:
    soup = BeautifulSoup(f"<html><body>{GRID}</body></html>", "html.parser")
    soup.final_url = final_url
    return soup


def test_removed_set_redirect_is_refused() -> None:
    try:
        ensure_tpdb_page_not_redirected("https://theposterdb.com/set/438902", _soup("https://theposterdb.com/"))
    except RuntimeError as exc:
        assert "438902" in str(exc) and "no longer exists" in str(exc)
    else:
        raise AssertionError("homepage redirect was accepted as a set")


def test_real_set_and_unknown_final_url_pass() -> None:
    ensure_tpdb_page_not_redirected("https://theposterdb.com/set/438902", _soup("https://theposterdb.com/set/438902"))
    ensure_tpdb_page_not_redirected("https://theposterdb.com/set/438902", _soup("https://www.theposterdb.com/set/438902/"))
    ensure_tpdb_page_not_redirected("https://theposterdb.com/user/Starap", _soup("https://theposterdb.com/user/starap"))
    # No landing URL recorded (older caller / mock) — don't block.
    ensure_tpdb_page_not_redirected("https://theposterdb.com/set/1", BeautifulSoup(GRID, "html.parser"))


def test_scrape_refuses_homepage_for_a_set_url() -> None:
    original = core.cook_soup
    core.cook_soup = lambda url, **kw: _soup("https://theposterdb.com/")
    try:
        core.scrape("https://theposterdb.com/set/438902")
    except RuntimeError as exc:
        assert "no longer exists" in str(exc)
    else:
        raise AssertionError("scrape() returned posters from the homepage")
    finally:
        core.cook_soup = original


if __name__ == "__main__":
    test_removed_set_redirect_is_refused()
    test_real_set_and_unknown_final_url_pass()
    test_scrape_refuses_homepage_for_a_set_url()
    print("ok")
