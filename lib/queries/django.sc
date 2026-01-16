// JASM - Django/Python endpoint detection query
// Finds URL patterns from urls.py and view functions with request handling

@main def exec(cpgFile: String, outFile: String): Unit = {
  // Load the CPG
  loadCpg(cpgFile)

  // Strategy 1: Find URL patterns in urls.py files
  val urlPatterns = cpg.file
    .name(".*urls\\.py")
    .ast
    .isCall
    .name("(path|re_path|url)")
    .map { call =>
      val args = call.argument.l

      // First argument is the path pattern
      val pathArg = args.find(_.order == 1)
      val path = pathArg.map { arg =>
        arg.code.replaceAll("^['\"]|['\"]$", "")
          .replaceAll("^r['\"]|['\"]$", "") // Handle raw strings
      }.getOrElse("")

      // Second argument is the view reference
      val viewArg = args.find(_.order == 2)
      val viewRef = viewArg.map(_.code).getOrElse("")

      // Try to extract view name from reference
      val viewName = extractViewName(viewRef)

      Map(
        "urlPath" -> path,
        "viewRef" -> viewRef,
        "viewName" -> viewName,
        "file" -> call.file.name.headOption.getOrElse(""),
        "lineNumber" -> call.lineNumber.getOrElse(-1)
      )
    }.l

  // Strategy 2: Find view functions that handle requests
  val viewFunctions = cpg.method
    .where(_.parameter.name("request"))
    .filter { m =>
      // Filter to likely Django views
      m.filename.contains(".py") &&
      !m.name.startsWith("_") &&
      !m.name.startsWith("__")
    }
    .map { method =>
      // Find request data access patterns
      val inputs = findRequestInputs(method)

      // Detect HTTP methods from decorators or conditionals
      val httpMethods = detectHttpMethods(method)

      Map(
        "handler" -> method.fullName,
        "functionName" -> method.name,
        "file" -> method.filename,
        "lineNumber" -> method.lineNumber.getOrElse(-1),
        "httpMethods" -> httpMethods,
        "inputs" -> inputs
      )
    }.l

  // Correlate URL patterns with view functions
  val endpoints = correlateUrlsAndViews(urlPatterns, viewFunctions)

  // Write output as JSON
  val json = toJson(endpoints)
  java.nio.file.Files.write(
    java.nio.file.Paths.get(outFile),
    json.getBytes(java.nio.charset.StandardCharsets.UTF_8)
  )
}

def extractViewName(viewRef: String): String = {
  // Handle various Django view reference patterns
  // views.my_view, MyViewClass.as_view(), include()
  val patterns = List(
    """(\w+)\.as_view\(\)""".r,
    """views\.(\w+)""".r,
    """(\w+)""".r
  )

  patterns.flatMap(_.findFirstMatchIn(viewRef).map(_.group(1))).headOption.getOrElse(viewRef)
}

def findRequestInputs(method: io.shiftleft.codepropertygraph.generated.nodes.Method): List[Map[String, Any]] = {
  // Find request.GET, request.POST, request.body, request.data patterns
  val inputPatterns = Map(
    "request\\.GET" -> "query",
    "request\\.POST" -> "form",
    "request\\.body" -> "body",
    "request\\.data" -> "body",  // DRF
    "request\\.FILES" -> "file",
    "request\\.COOKIES" -> "cookie",
    "request\\.META" -> "header",
    "request\\.headers" -> "header"
  )

  val inputs = scala.collection.mutable.ListBuffer[Map[String, Any]]()

  method.ast.isCall.foreach { call =>
    val code = call.code

    inputPatterns.foreach { case (pattern, inputType) =>
      if (code.contains(pattern.replace("\\.", "."))) {
        // Try to extract parameter name from .get() calls
        val paramName = extractParamNameFromCode(code)

        inputs += Map(
          "type" -> inputType,
          "name" -> paramName,
          "code" -> code.take(100) // Truncate long code snippets
        )
      }
    }
  }

  // Deduplicate by type and name
  inputs.toList
    .groupBy(m => (m("type"), m("name")))
    .map(_._2.head)
    .toList
}

def extractParamNameFromCode(code: String): String = {
  // Pattern: request.GET.get('param_name') or request.GET['param_name']
  val patterns = List(
    """\.(get|getlist)\s*\(\s*['"]([\w-]+)['"]""".r,
    """\[\s*['"]([\w-]+)['"]\s*\]""".r
  )

  patterns.flatMap { p =>
    p.findFirstMatchIn(code).map { m =>
      if (m.groupCount >= 2) m.group(2) else m.group(1)
    }
  }.headOption.getOrElse("")
}

def detectHttpMethods(method: io.shiftleft.codepropertygraph.generated.nodes.Method): List[String] = {
  val methods = scala.collection.mutable.Set[String]()

  // Check for decorator-based method restrictions
  method.annotation.foreach { a =>
    val name = a.name.toLowerCase
    if (name.contains("require_get") || name.contains("require_http_methods")) {
      // Parse methods from decorator
      if (a.code.toLowerCase.contains("get")) methods += "GET"
      if (a.code.toLowerCase.contains("post")) methods += "POST"
      if (a.code.toLowerCase.contains("put")) methods += "PUT"
      if (a.code.toLowerCase.contains("delete")) methods += "DELETE"
      if (a.code.toLowerCase.contains("patch")) methods += "PATCH"
    }
    if (name.contains("api_view")) {
      // DRF api_view decorator
      if (a.code.toLowerCase.contains("get")) methods += "GET"
      if (a.code.toLowerCase.contains("post")) methods += "POST"
      if (a.code.toLowerCase.contains("put")) methods += "PUT"
      if (a.code.toLowerCase.contains("delete")) methods += "DELETE"
      if (a.code.toLowerCase.contains("patch")) methods += "PATCH"
    }
  }

  // Check for conditional method checks in code
  method.ast.isCall.filter(_.code.contains("request.method")).foreach { call =>
    val code = call.code.toUpperCase
    if (code.contains("GET")) methods += "GET"
    if (code.contains("POST")) methods += "POST"
    if (code.contains("PUT")) methods += "PUT"
    if (code.contains("DELETE")) methods += "DELETE"
    if (code.contains("PATCH")) methods += "PATCH"
  }

  // Default to GET if no methods detected
  if (methods.isEmpty) methods += "GET"

  methods.toList.sorted
}

def correlateUrlsAndViews(
  urlPatterns: List[Map[String, Any]],
  viewFunctions: List[Map[String, Any]]
): List[Map[String, Any]] = {

  val endpoints = scala.collection.mutable.ListBuffer[Map[String, Any]]()

  urlPatterns.foreach { urlPattern =>
    val viewName = urlPattern("viewName").toString
    val urlPath = urlPattern("urlPath").toString

    // Find matching view function
    val matchingView = viewFunctions.find { view =>
      val funcName = view("functionName").toString
      viewName == funcName || viewName.contains(funcName) || funcName.contains(viewName)
    }

    matchingView match {
      case Some(view) =>
        val httpMethods = view("httpMethods").asInstanceOf[List[String]]
        val inputs = view("inputs").asInstanceOf[List[Map[String, Any]]]

        // Create endpoint for each HTTP method
        httpMethods.foreach { httpMethod =>
          endpoints += Map(
            "path" -> convertDjangoPath(urlPath),
            "method" -> httpMethod,
            "handler" -> view("handler"),
            "file" -> view("file"),
            "lineNumber" -> view("lineNumber"),
            "parameters" -> inputs.map { input =>
              Map(
                "name" -> input("name"),
                "type" -> input("type")
              )
            }
          )
        }

      case None =>
        // URL pattern without matched view - still include it
        endpoints += Map(
          "path" -> convertDjangoPath(urlPath),
          "method" -> "GET",
          "handler" -> urlPattern("viewRef"),
          "file" -> urlPattern("file"),
          "lineNumber" -> urlPattern("lineNumber"),
          "parameters" -> List.empty
        )
    }
  }

  // Add view functions that weren't matched to URL patterns
  viewFunctions.foreach { view =>
    val funcName = view("functionName").toString
    val alreadyMatched = endpoints.exists { e =>
      e("handler").toString.contains(funcName)
    }

    if (!alreadyMatched) {
      val httpMethods = view("httpMethods").asInstanceOf[List[String]]
      val inputs = view("inputs").asInstanceOf[List[Map[String, Any]]]

      httpMethods.foreach { httpMethod =>
        endpoints += Map(
          "path" -> s"[unmatched]/${funcName}",
          "method" -> httpMethod,
          "handler" -> view("handler"),
          "file" -> view("file"),
          "lineNumber" -> view("lineNumber"),
          "parameters" -> inputs.map { input =>
            Map(
              "name" -> input("name"),
              "type" -> input("type")
            )
          }
        )
      }
    }
  }

  endpoints.toList
}

def convertDjangoPath(path: String): String = {
  // Convert Django path patterns to OpenAPI-style patterns
  // <int:id> -> {id}, <str:name> -> {name}, <pk> -> {pk}
  path
    .replaceAll("<(int|str|slug|uuid|path):([^>]+)>", "{$2}")
    .replaceAll("<([^>]+)>", "{$1}")
    .replaceAll("\\(\\?P<([^>]+)>[^)]+\\)", "{$1}") // Regex named groups
}

def toJson(endpoints: List[Map[String, Any]]): String = {
  def valueToJson(value: Any): String = value match {
    case s: String => "\"" + escapeJson(s) + "\""
    case n: Number => n.toString
    case b: Boolean => b.toString
    case l: List[_] => l.map(valueToJson).mkString("[", ", ", "]")
    case m: Map[_, _] => mapToJson(m.asInstanceOf[Map[String, Any]])
    case null => "null"
    case other => "\"" + escapeJson(other.toString) + "\""
  }

  def mapToJson(m: Map[String, Any]): String = {
    val entries = m.map { case (k, v) => "\"" + escapeJson(k) + "\": " + valueToJson(v) }
    entries.mkString("{", ", ", "}")
  }

  endpoints.map(mapToJson).mkString("[\n  ", ",\n  ", "\n]")
}

def escapeJson(s: String): String = {
  s.replace("\\", "\\\\")
   .replace("\"", "\\\"")
   .replace("\n", "\\n")
   .replace("\r", "\\r")
   .replace("\t", "\\t")
}
