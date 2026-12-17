v1 REST API Plugin for Fess
[![Java CI with Maven](https://github.com/codelibs/fess-webapp-v1-api/actions/workflows/maven.yml/badge.svg)](https://github.com/codelibs/fess-webapp-v1-api/actions/workflows/maven.yml)
==========================

## Overview

This plugin provides the v1 REST API surface (`/api/v1/*`) for the Fess web
application. It registers `SearchApiManager` and `ChatApiManager` with the Fess
`WebApiManagerFactory`, exposing the following endpoints:

- `/api/v1/documents` (search)
- `/api/v1/documents/{id}/favorite`
- `/api/v1/documents/all` (scroll)
- `/api/v1/labels`
- `/api/v1/popular-words`
- `/api/v1/favorites`
- `/api/v1/health`
- `/api/v1/suggest-words`
- `/api/v1/chat`
- `/api/v1/chat/stream`

## Installation

Install it from the Fess admin UI, under System > Plugin, or place the jar
manually:

1. Download `fess-webapp-v1-api-X.X.X.jar` from the
   [CodeLibs repository](https://maven.codelibs.org/release/org/codelibs/fess/fess-webapp-v1-api/)
   (15.7.0 and earlier are on
   [Maven Central](https://repo1.maven.org/maven2/org/codelibs/fess/fess-webapp-v1-api/)).
2. Copy it to `$FESS_HOME/app/WEB-INF/plugin` (`/usr/share/fess/app/WEB-INF/plugin`
   for a package install).
3. Restart Fess.
