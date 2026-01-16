// JASM - Spring/Java endpoint detection query
// Finds @RequestMapping, @GetMapping, etc. and their input parameters

import scala.util.{Try, Success, Failure}

@main def exec(cpgFile: String, outFile: String): Unit = {
  // Load the CPG
  loadCpg(cpgFile)

  // Find all methods with request mapping annotations
  val mappingAnnotations = Set(
    "RequestMapping", "GetMapping", "PostMapping",
    "PutMapping", "DeleteMapping", "PatchMapping"
  )

  val inputAnnotations = Set(
    "RequestParam", "PathVariable", "RequestBody",
    "RequestHeader", "CookieValue", "ModelAttribute"
  )

  val endpoints = cpg.method
    .where(_.annotation.name(".*(" + mappingAnnotations.mkString("|") + ").*"))
    .map { method =>
      val annotations = method.annotation.l

      // Find the mapping annotation
      val mappingAnnotation = annotations.find { a =>
        mappingAnnotations.exists(m => a.name.contains(m))
      }

      // Extract HTTP method from annotation type
      val httpMethod = mappingAnnotation.map(_.name).getOrElse("GET") match {
        case n if n.contains("GetMapping") => "GET"
        case n if n.contains("PostMapping") => "POST"
        case n if n.contains("PutMapping") => "PUT"
        case n if n.contains("DeleteMapping") => "DELETE"
        case n if n.contains("PatchMapping") => "PATCH"
        case n if n.contains("RequestMapping") =>
          // Try to extract method from RequestMapping parameters
          extractRequestMappingMethod(mappingAnnotation)
        case _ => "GET"
      }

      // Extract path from annotation
      val path = mappingAnnotation.map { a =>
        extractPath(a)
      }.getOrElse("/")

      // Extract class-level RequestMapping path prefix
      val classPath = method.typeDecl.annotation
        .name(".*RequestMapping.*")
        .headOption
        .map(extractPath)
        .getOrElse("")

      val fullPath = normalizePath(classPath + path)

      // Find input parameters with annotations
      val parameters = method.parameter
        .filter { p =>
          p.annotation.exists { a =>
            inputAnnotations.exists(ia => a.name.contains(ia))
          }
        }
        .map { p =>
          val paramAnnotation = p.annotation.l.find { a =>
            inputAnnotations.exists(ia => a.name.contains(ia))
          }

          val paramType = paramAnnotation.map(_.name).getOrElse("unknown") match {
            case n if n.contains("PathVariable") => "path"
            case n if n.contains("RequestParam") => "query"
            case n if n.contains("RequestBody") => "body"
            case n if n.contains("RequestHeader") => "header"
            case n if n.contains("CookieValue") => "cookie"
            case n if n.contains("ModelAttribute") => "form"
            case _ => "unknown"
          }

          // Extract parameter name (from annotation or parameter name)
          val paramName = extractParamName(paramAnnotation, p.name)

          // Check if required (default true for path variables)
          val required = paramType == "path" || !paramAnnotation.exists { a =>
            a.code.contains("required") && a.code.contains("false")
          }

          Map(
            "name" -> paramName,
            "type" -> paramType,
            "dataType" -> cleanTypeName(p.typeFullName),
            "required" -> required
          )
        }.l

      Map(
        "path" -> fullPath,
        "method" -> httpMethod,
        "handler" -> method.fullName,
        "file" -> method.filename,
        "lineNumber" -> method.lineNumber.getOrElse(-1),
        "parameters" -> parameters
      )
    }.l

  // Write output as JSON
  val json = toJson(endpoints)
  java.nio.file.Files.write(
    java.nio.file.Paths.get(outFile),
    json.getBytes(java.nio.charset.StandardCharsets.UTF_8)
  )
}

def extractPath(annotation: io.shiftleft.codepropertygraph.generated.nodes.Annotation): String = {
  // Try to extract path from annotation parameters
  val code = annotation.code

  // Pattern: @GetMapping("/path") or @GetMapping(value="/path") or @GetMapping(path="/path")
  val patterns = List(
    """(?:value|path)\s*=\s*"([^"]+)"""".r,
    """(?:value|path)\s*=\s*\{?\s*"([^"]+)"""".r,
    """\(\s*"([^"]+)"\s*\)""".r,
    """\(\s*"([^"]+)".*\)""".r
  )

  patterns.flatMap(_.findFirstMatchIn(code).map(_.group(1))).headOption.getOrElse("/")
}

def extractRequestMappingMethod(annotation: Option[io.shiftleft.codepropertygraph.generated.nodes.Annotation]): String = {
  annotation.map { a =>
    val code = a.code
    if (code.contains("RequestMethod.POST")) "POST"
    else if (code.contains("RequestMethod.PUT")) "PUT"
    else if (code.contains("RequestMethod.DELETE")) "DELETE"
    else if (code.contains("RequestMethod.PATCH")) "PATCH"
    else if (code.contains("RequestMethod.HEAD")) "HEAD"
    else if (code.contains("RequestMethod.OPTIONS")) "OPTIONS"
    else "GET"
  }.getOrElse("GET")
}

def extractParamName(
  annotation: Option[io.shiftleft.codepropertygraph.generated.nodes.Annotation],
  defaultName: String
): String = {
  annotation.flatMap { a =>
    val code = a.code
    // Pattern: @RequestParam("name") or @RequestParam(name="name") or @RequestParam(value="name")
    val patterns = List(
      """(?:name|value)\s*=\s*"([^"]+)"""".r,
      """\(\s*"([^"]+)"\s*\)""".r
    )
    patterns.flatMap(_.findFirstMatchIn(code).map(_.group(1))).headOption
  }.getOrElse(defaultName)
}

def normalizePath(path: String): String = {
  val cleaned = path.replaceAll("//+", "/")
  if (cleaned.isEmpty) "/" else if (cleaned.startsWith("/")) cleaned else "/" + cleaned
}

def cleanTypeName(fullName: String): String = {
  // Simplify Java type names
  fullName.split("\\.").lastOption.getOrElse(fullName)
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
