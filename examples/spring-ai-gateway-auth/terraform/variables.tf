variable "region" {
  description = "AWS region"
  type        = string
  default     = "us-east-1"
}

variable "name" {
  description = "Prefix of all resource names"
  type        = string
  default     = "springAiGwAuth"
}

variable "image_tag" {
  description = "Tag of the agent image in ECR, written by build-and-push.sh"
  type        = string
  default     = "latest"
}
