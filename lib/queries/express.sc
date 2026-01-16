// JASM - Express/Node.js endpoint detection query
// Finds Express route definitions and request parameter usage

@main def exec(cpgFile: String, outFile: String): Unit = {
  // Load the CPG
  loadCpg(cpgFile)

  // HTTP methods used in Express routing
  val routeMethods = Set("get", "post", "put", "delete", "patch", "head", "options", "all", "use")

  // Find Express route definitions
  // Patterns: app.get('/path', handler), router.post('/path', handler)
  val endpoints = cpg.call
    .filter { call =>
      val methodName = call.name.toLowerCase
      routeMethods.contains(methodName) && {
        // Check if it's called on app, router, or similar
        val code = call.code.toLowerCase
        code.contains("app.") ||
        code.contains("router.") ||
        code.contains("route.") ||
        code.contains("server.")
      }
    }
    .map { call =>
      val httpMethod = call.name.toUpperCase match {
        case "ALL" => "*"
        case "USE" => "*"
        case m => m
      }

      // Extract path from first argument
      val pathArg = call.argument.find(_.order == 1)
      val path = pathArg.map { arg =>
        // Clean up quotes and template literals
        arg.code
          .replaceAll("^['\"`]|['\"`]$", "")
          .replaceAll("\\$\\{[^}]+\\}", "*") // Template literal vars
      }.getOrElse("/")

      // Find handler function(s) - typically last argument(s)
      val handlers = call.argument
        .filter(_.order > 1)
        .filter { arg =>
          arg.code.contains("=>") ||
          arg.code.contains("function") ||
          !arg.code.matches("^['\"`].*") // Not a string
        }

      // Analyze handlers for request parameter usage
      val parameters = handlers.flatMap { handler =>
        analyzeExpressHandler(handler)
      }.l.distinct

      Map(
        "path" -> convertExpressPath(path),
        "method" -> httpMethod,
        "handler" -> extractHandlerName(handlers.headOption),
        "file" -> call.file.name.headOption.getOrElse(""),
        "lineNumber" -> call.lineNumber.getOrElse(-1),
        "parameters" -> parameters
      )
    }
    .filter { e =>
      // Filter out middleware-only routes without paths
      e("path").toString != "/" || e("method").toString != "*"
    }
    .l

  // Also find route definitions using Router().route('/path')
  val routeChainEndpoints = findRouteChainEndpoints()

  val allEndpoints = (endpoints ++ routeChainEndpoints).distinctBy { e =>
    (e("path"), e("method"), e("file"), e("lineNumber"))
  }

  // Write output as JSON
  val json = toJson(allEndpoints)
  java.nio.file.Files.write(
    java.nio.file.Paths.get(outFile),
    json.getBytes(java.nio.charset.StandardCharsets.UTF_8)
  )
}

def analyzeExpressHandler(handler: io.shiftleft.codepropertygraph.generated.nodes.AstNode): List[Map[String, Any]] = {
  val parameters = scala.collection.mutable.ListBuffer[Map[String, Any]]()

  // Find req.params, req.query, req.body, etc. usage
  val inputPatterns = Map(
    "req.params" -> "path",
    "req.query" -> "query",
    "req.body" -> "body",
    "req.cookies" -> "cookie",
    "req.headers" -> "header",
    "req.files" -> "file",
    "req.file" -> "file",
    "request.params" -> "path",
    "request.query" -> "query",
    "request.body" -> "body"
  )

  // Search within handler's AST
  handler.ast.foreach { node =>
    val code = node match {
      case c: io.shiftleft.codepropertygraph.generated.nodes.Call => c.code
      case i: io.shiftleft.codepropertygraph.generated.nodes.Identifier => i.code
      case f: io.shiftleft.codepropertygraph.generated.nodes.FieldIdentifier => f.code
      case _ => ""
    }

    inputPatterns.foreach { case (pattern, inputType) =>
      if (code.contains(pattern)) {
        val paramName = extractParamName(code, pattern)
        parameters += Map(
          "name" -> paramName,
          "type" -> inputType
        )
      }
    }
  }

  // Deduplicate
  parameters.toList
    .groupBy(m => (m("type"), m("name")))
    .map(_._2.head)
    .toList
}

def extractParamName(code: String, pattern: String): String = {
  // Extract property name after pattern
  // req.params.id -> "id"
  // req.query['name'] -> "name"
  // req.body.user -> "user"

  val afterPattern = code.substring(code.indexOf(pattern) + pattern.length)

  // Try different patterns
  val patterns = List(
    """^\s*\.\s*(\w+)""".r,           // .propertyName
    """^\s*\[\s*['"](\w+)['"]\s*\]""".r, // ['propertyName']
    """^\s*\[\s*(\w+)\s*\]""".r       // [variableName]
  )

  patterns.flatMap(_.findFirstMatchIn(afterPattern).map(_.group(1))).headOption.getOrElse("")
}

def extractHandlerName(handler: Option[io.shiftleft.codepropertygraph.generated.nodes.AstNode]): String = {
  handler.map { h =>
    val code = h.code.take(50)
    if (code.contains("=>")) {
      // Arrow function - try to get meaningful name
      code.replaceAll("\\s*=>.*", "").replaceAll("[^\\w]", "")
    } else if (code.contains("function")) {
      // Named function
      """function\s+(\w+)""".r.findFirstMatchIn(code).map(_.group(1)).getOrElse("[anonymous]")
    } else {
      // Reference to a function
      code.replaceAll("[^\\w.]", "")
    }
  }.getOrElse("[handler]").take(50)
}

def convertExpressPath(path: String): String = {
  // Convert Express path patterns to OpenAPI-style
  // :id -> {id}
  // :userId -> {userId}
  path.replaceAll(":([\\w]+)", "{$1}")
}

def findRouteChainEndpoints(): List[Map[String, Any]] = {
  // Find patterns like:
  // router.route('/users').get(handler).post(handler)

  val endpoints = scala.collection.mutable.ListBuffer[Map[String, Any]]()
  val routeMethods = Set("get", "post", "put", "delete", "patch")

  cpg.call.name("route").foreach { routeCall =>
    // Get the path from route() call
    val pathArg = routeCall.argument.find(_.order == 1)
    val basePath = pathArg.map(_.code.replaceAll("^['\"`]|['\"`]$", "")).getOrElse("/")

    // Find chained method calls (.get(), .post(), etc.)
    var currentCall = routeCall

    cpg.call.filter { c =>
      routeMethods.contains(c.name.toLowerCase) &&
      c.lineNumber.getOrElse(0) >= routeCall.lineNumber.getOrElse(0) &&
      c.file.name.headOption == routeCall.file.name.headOption
    }.foreach { methodCall =>
      endpoints += Map(
        "path" -> convertExpressPath(basePath),
        "method" -> methodCall.name.toUpperCase,
        "handler" -> extractHandlerName(methodCall.argument.find(_.order == 1)),
        "file" -> methodCall.file.name.headOption.getOrElse(""),
        "lineNumber" -> methodCall.lineNumber.getOrElse(-1),
        "parameters" -> List.empty
      )
    }
  }

  endpoints.toList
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

  if (endpoints.isEmpty) "[]"
  else endpoints.map(mapToJson).mkString("[\n  ", ",\n  ", "\n]")
}

def escapeJson(s: String): String = {
  s.replace("\\", "\\\\")
   .replace("\"", "\\\"")
   .replace("\n", "\\n")
   .replace("\r", "\\r")
   .replace("\t", "\\t")
}
